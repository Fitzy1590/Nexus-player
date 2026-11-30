//! librqbit session embedded as a library; media is only reachable through the loopback proxy.
use super::stream_proxy::{self, Opened, Opener};
use crate::diag;
use librqbit::{api::TorrentIdOrHash, AddTorrent, AddTorrentOptions, AddTorrentResponse, Session, SessionOptions};
use std::{collections::{HashMap, HashSet}, path::PathBuf, sync::{Arc, Mutex}};

const VIDEO_EXT: [&str; 8] = ["mkv", "mp4", "m4v", "ts", "m2ts", "webm", "avi", "mov"];

/// Largest video file, else largest file. `files` = (name, length).
pub fn pick_file(files: &[(String, u64)]) -> Option<usize> {
    let vid = |n: &str| n.rsplit('.').next().map(|e| VIDEO_EXT.contains(&e.to_ascii_lowercase().as_str())).unwrap_or(false);
    let best = |only_video: bool| files.iter().enumerate().filter(|(_, (n, _))| !only_video || vid(n)).max_by_key(|(_, (_, l))| *l).map(|(i, _)| i);
    best(true).or_else(|| best(false))
}

pub struct Engine {
    session: Arc<Session>,
    port: u16,
    token: String,
    urls: Mutex<HashMap<String, (usize, String)>>, // magnet → (torrent id, stream url)
}

impl Engine {
    /// `dir`: download folder (partial data is deleted when an item is removed).
    pub async fn start(dir: PathBuf) -> anyhow::Result<Self> {
        let session = Session::new_with_opts(dir, SessionOptions {
            disable_local_service_discovery: true, // no LAN multicast
            listen: None,                          // no inbound listener / UPnP
            persistence: None,
            ..Default::default()
        }).await?;
        let (listener, port) = stream_proxy::bind().await?;
        diag::log("torrent", || format!("engine started, proxy on 127.0.0.1:{port}"));
        let token = stream_proxy::token();
        let s = session.clone();
        let open: Opener = Arc::new(move |path: String| {
            let s = s.clone();
            Box::pin(async move {
                let mut p = path.split('/');
                let (id, idx): (usize, usize) = (p.next()?.parse().ok()?, p.next()?.parse().ok()?);
                let mime = stream_proxy::mime_for(p.next().unwrap_or(""));
                let h = s.get(TorrentIdOrHash::Id(id))?;
                let fs = h.stream(idx).await.ok()?;
                Some(Opened { len: fs.len(), mime, body: Box::new(fs) })
            })
        });
        tokio::spawn(stream_proxy::serve(listener, port, token.clone(), open));
        Ok(Self { session, port, token, urls: Mutex::new(HashMap::new()) })
    }

    /// Add a (validated) magnet and return the loopback URL for its main video file.
    pub async fn add_magnet(&self, magnet: &str) -> anyhow::Result<String> {
        if let Some((_, u)) = self.urls.lock().unwrap().get(magnet) { return Ok(u.clone()); }
        let (id, h) = match self.session.add_torrent(AddTorrent::from_url(magnet), Some(AddTorrentOptions::default())).await? {
            AddTorrentResponse::Added(id, h) | AddTorrentResponse::AlreadyManaged(id, h) => (id, h),
            AddTorrentResponse::ListOnly(_) => anyhow::bail!("list-only response"),
        };
        diag::log("torrent", || format!("added id={id} {magnet}"));
        h.wait_until_initialized().await?;
        let files: Vec<(String, u64)> = h.with_metadata(|m| m.file_infos.iter().map(|f| (f.relative_filename.to_string_lossy().into_owned(), f.len)).collect())?;
        let idx = pick_file(&files).ok_or_else(|| anyhow::anyhow!("torrent has no files"))?;
        self.session.update_only_files(&h, &HashSet::from([idx])).await?; // don't compete with other files
        let name = files[idx].0.rsplit(['/', '\\']).next().unwrap_or("video").replace(|c: char| !c.is_ascii_alphanumeric() && c != '.', "_");
        let url = format!("http://127.0.0.1:{}/{}/{id}/{idx}/{name}", self.port, self.token);
        diag::log("torrent", || format!("file {idx} {} ({} bytes) of {} files", files[idx].0, files[idx].1, files.len()));
        self.urls.lock().unwrap().insert(magnet.to_string(), (id, url.clone()));
        Ok(url)
    }

    /// Stop and delete downloaded data for a removed playlist item.
    pub async fn forget(&self, magnet: &str) {
        let id = self.urls.lock().unwrap().remove(magnet).map(|(id, _)| id);
        if let Some(id) = id { let _ = self.session.delete(TorrentIdOrHash::Id(id), true).await; }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn picks_main_video() {
        let f = |v: &[(&str, u64)]| v.iter().map(|(n, l)| (n.to_string(), *l)).collect::<Vec<_>>();
        assert_eq!(pick_file(&f(&[("a/readme.txt", 9_000_000_000), ("a/Movie.MKV", 5_000), ("a/sample.mkv", 10)])), Some(1));
        assert_eq!(pick_file(&f(&[("x.bin", 5), ("y.bin", 9)])), Some(1));
        assert_eq!(pick_file(&[]), None);
    }
}
