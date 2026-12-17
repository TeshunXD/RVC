package app.nocturne.player.data

import android.net.Uri
import kotlinx.coroutines.flow.MutableSharedFlow

object DiscordAuthCoordinator {
    val redirects = MutableSharedFlow<Uri>(replay = 1, extraBufferCapacity = 1)
    fun emit(uri: Uri) { redirects.tryEmit(uri) }
}
