package ws.karmanov.mycashback.ocr

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import ws.karmanov.mycashback.MainActivity
import ws.karmanov.mycashback.MyCashbackApplication
import ws.karmanov.mycashback.ui.importing.MAX_SCREENSHOTS
import ws.karmanov.mycashback.ui.importing.PickResult
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The process-scoped [ActivityPickerBridge]: a pick survives the Activity's recreation, a result that
 * reaches a restarted process is handed on, an empty result is a cancel, and [MainActivity] attaches
 * its launcher for its lifetime.
 *
 * A recreation is reproduced with the result registry an Activity uses: the old registry saves its
 * state and is unregistered, a new one restores it and the contract is registered again under the
 * same key, as `ComponentActivity` does in the recreated `onCreate`. The registries record launches
 * instead of opening the system picker.
 */
@RunWith(AndroidJUnit4::class)
class PickerBridgeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }

    /** A registry that records launches and never opens anything. */
    private class RecordingRegistry : ActivityResultRegistry() {
        val launched = mutableListOf<Int>()

        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            launched += requestCode
        }
    }

    private fun RecordingRegistry.registerPicker(bridge: ActivityPickerBridge): ActivityResultLauncher<PickVisualMediaRequest> =
        register(KEY, bridge.contract, bridge::deliver).also(bridge::attach)

    private suspend fun awaitLaunch(registry: RecordingRegistry): Int = withTimeout(5_000) {
        while (onMain { registry.launched.isEmpty() }) delay(10)
        onMain { registry.launched.single() }
    }

    @Test
    fun aResultDeliveredToAReRegisteredLauncherCompletesThePendingPick() = runBlocking {
        val bridge = ActivityPickerBridge()
        val first = RecordingRegistry()
        val firstLauncher = onMain { first.registerPicker(bridge) }

        val pick = async { bridge.pick(MAX_SCREENSHOTS) }
        val requestCode = awaitLaunch(first)
        assertTrue(onMain { bridge.isPicking })

        // The Activity is recreated while the picker is open.
        val second = RecordingRegistry()
        onMain {
            val state = Bundle()
            first.onSaveInstanceState(state)
            bridge.detach(firstLauncher)
            firstLauncher.unregister()
            second.onRestoreInstanceState(state)
            second.registerPicker(bridge)
        }
        assertTrue(onMain { bridge.isAttached })

        val picked = listOf(Uri.parse("content://media/picker/0/1"), Uri.parse("content://media/picker/0/2"))
        assertTrue(onMain { second.dispatchResult(requestCode, Activity.RESULT_OK, pickedIntent(picked)) }, "the new registry knows the request")

        val result = assertIs<PickResult.Picked>(withTimeout(5_000) { pick.await() })
        assertEquals(picked.map(::UriScreenshot), result.screenshots)
        assertFalse(onMain { bridge.isPicking })
        assertTrue(second.launched.isEmpty(), "the picker was not opened again")
    }

    @Test
    fun aCancelledPickGivesCancelled() = runBlocking {
        val bridge = ActivityPickerBridge()
        val registry = RecordingRegistry()
        onMain { registry.registerPicker(bridge) }

        val pick = async { bridge.pick(MAX_SCREENSHOTS) }
        val requestCode = awaitLaunch(registry)
        onMain { registry.dispatchResult(requestCode, Activity.RESULT_CANCELED, null) }

        assertEquals(PickResult.Cancelled, withTimeout(5_000) { pick.await() })
        assertFalse(onMain { bridge.isPicking })
    }

    @Test
    fun withoutAnActivityAPickIsCancelledAndAStaleDetachKeepsTheNewLauncher() = runBlocking {
        val bridge = ActivityPickerBridge()
        assertEquals(PickResult.Cancelled, bridge.pick(MAX_SCREENSHOTS))

        val old = RecordingRegistry()
        val new = RecordingRegistry()
        onMain {
            val oldLauncher = old.registerPicker(bridge)
            new.registerPicker(bridge)
            // The old Activity is destroyed after the new one was created.
            bridge.detach(oldLauncher)
        }
        assertTrue(onMain { bridge.isAttached })

        val pick = async { bridge.pick(MAX_SCREENSHOTS) }
        val requestCode = awaitLaunch(new)
        assertTrue(old.launched.isEmpty())
        onMain { new.dispatchResult(requestCode, Activity.RESULT_OK, Intent()) }
        assertEquals(PickResult.Cancelled, withTimeout(5_000) { pick.await() }, "an empty result")
    }

    private fun pickedIntent(uris: List<Uri>) = Intent().apply {
        clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    }

    @Test
    fun aResultReachingARestartedProcessIsHandedOn() = runBlocking {
        // The process that opened the picker.
        val before = ActivityPickerBridge()
        val first = RecordingRegistry()
        onMain { first.registerPicker(before) }
        val pick = async { before.pick(MAX_SCREENSHOTS) }
        val requestCode = awaitLaunch(first)
        val state = Bundle()
        onMain { first.onSaveInstanceState(state) }
        pick.cancel()

        // The process was killed and started again: a new bridge, a restored registry.
        val unclaimed = mutableListOf<List<UriScreenshot>>()
        val after = ActivityPickerBridge(onUnclaimed = { unclaimed += it })
        val second = RecordingRegistry()
        onMain {
            second.onRestoreInstanceState(state)
            second.registerPicker(after)
        }
        val picked = listOf(Uri.parse("content://media/picker/0/1"), Uri.parse("content://media/picker/0/2"))
        assertTrue(onMain { second.dispatchResult(requestCode, Activity.RESULT_OK, pickedIntent(picked)) })

        assertEquals(listOf(picked.map(::UriScreenshot)), onMain { unclaimed.toList() })
        assertFalse(onMain { after.isPicking })
    }

    @Test
    fun anEmptyUnclaimedResultIsDropped() {
        val unclaimed = mutableListOf<List<UriScreenshot>>()
        val bridge = ActivityPickerBridge(onUnclaimed = { unclaimed += it })
        onMain { bridge.deliver(emptyList()) }
        assertTrue(unclaimed.isEmpty())
    }

    @Test
    fun theLateResultOfACancelledPickIsDropped() = runBlocking {
        val unclaimed = mutableListOf<List<UriScreenshot>>()
        val bridge = ActivityPickerBridge(onUnclaimed = { unclaimed += it })
        val registry = RecordingRegistry()
        onMain { registry.registerPicker(bridge) }

        val pick = async { bridge.pick(MAX_SCREENSHOTS) }
        val requestCode = awaitLaunch(registry)
        pick.cancel()
        pick.join()
        assertFalse(onMain { bridge.isPicking }, "a cancelled caller forgets its pick")

        val picked = listOf(Uri.parse("content://media/picker/0/1"))
        onMain { registry.dispatchResult(requestCode, Activity.RESULT_OK, pickedIntent(picked)) }
        assertTrue(onMain { unclaimed.isEmpty() }, "the late result is neither imported nor kept")
    }

    @Test
    fun aSecondPickGivesUpTheWaitingOne() = runBlocking {
        val bridge = ActivityPickerBridge()
        val registry = RecordingRegistry()
        onMain { registry.registerPicker(bridge) }

        val first = async { bridge.pick(MAX_SCREENSHOTS) }
        awaitLaunch(registry)
        val second = async { bridge.pick(MAX_SCREENSHOTS) }
        assertEquals(PickResult.Cancelled, withTimeout(5_000) { first.await() })
        withTimeout(5_000) { while (onMain { registry.launched.size } < 2) delay(10) }
        val requestCode = onMain { registry.launched.last() }

        val picked = listOf(Uri.parse("content://media/picker/0/3"))
        onMain { registry.dispatchResult(requestCode, Activity.RESULT_OK, pickedIntent(picked)) }
        val result = assertIs<PickResult.Picked>(withTimeout(5_000) { second.await() })
        assertEquals(picked.map(::UriScreenshot), result.screenshots)
    }

    @Test
    fun mainActivityAttachesItsLauncherForItsLifetime() {
        val app = instrumentation.targetContext.applicationContext as MyCashbackApplication
        val bridge = app.pickerBridge
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertTrue(onMain { bridge.isAttached })
            scenario.recreate()
            assertTrue(onMain { bridge.isAttached }, "the recreated Activity attached its own launcher")
            scenario.moveToState(Lifecycle.State.DESTROYED)
            assertFalse(onMain { bridge.isAttached }, "detached when the Activity is destroyed")
        }
    }

    private companion object {
        // The key ComponentActivity gives its first registration.
        const val KEY = "activity_rq#0"
    }
}
