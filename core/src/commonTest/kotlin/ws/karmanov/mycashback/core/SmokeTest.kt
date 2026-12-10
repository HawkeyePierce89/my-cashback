package ws.karmanov.mycashback.core

import kotlin.test.Test
import kotlin.test.assertEquals

class SmokeTest {
    @Test
    fun coreModuleIsReachableFromCommonTests() {
        assertEquals("core", CoreInfo.MODULE_NAME)
    }
}
