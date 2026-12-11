package ws.karmanov.mycashback.ui.app

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CoroutineScope

/**
 * Keeps a plain-Kotlin state holder alive for as long as its owner (a navigation entry): across
 * Android configuration changes, and until the user leaves the screen. The holder runs its work in
 * [viewModelScope], which is cancelled when the entry is cleared.
 */
class HolderViewModel<T : Any>(create: (CoroutineScope) -> T) : ViewModel() {
    /** The holder, created once with this view model's scope. */
    val holder: T = create(viewModelScope)
}

/**
 * The holder of type [T] for the current navigation entry, created by [create] on first use and
 * kept by the entry's view model store afterwards.
 */
@Composable
inline fun <reified T : Any> rememberHolder(noinline create: (CoroutineScope) -> T): T =
    viewModel(key = T::class.toString()) { HolderViewModel(create) }.holder
