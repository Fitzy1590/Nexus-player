package com.nexus.player.cast

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** In-process link between [com.nexus.player.service.ShieldCastDaemon] and the player UI. */
object CastBus {
    /** Non-Play commands for the active player. Dropped when nothing collects. */
    val commands = MutableSharedFlow<CastCommand>(extraBufferCapacity = 16)
    /** Set by MainActivity once a second while a player exists, null otherwise. */
    @Volatile var heartbeat: Heartbeat? = null
    /** Current pairing PIN while the daemon runs; shown on the TV home screen. */
    val pin = MutableStateFlow<String?>(null)
}
