import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ManifestPermissionsTest {
    private val dir: File = Files.createTempDirectory("manifest-permissions").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun manifest(body: String): File = File(dir, "AndroidManifest.xml").apply {
        writeText(
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"a.b\">\n" +
                body + "\n" +
                "<application android:label=\"x\">\n" +
                "<receiver android:name=\".R\" android:permission=\"android.permission.DUMP\" />\n" +
                "</application>\n" +
                "</manifest>\n",
        )
    }

    @Test
    fun aManifestWithoutRequestsHasNone() {
        // A declared <permission> and a component's android:permission are not requests.
        val file = manifest("""<permission android:name="a.b.OWN" android:protectionLevel="signature" />""")
        assertEquals(emptyList(), ManifestPermissions.requested(file))
    }

    @Test
    fun findsEveryKindOfRequest() {
        val file = manifest(
            """
            <uses-permission android:name="android.permission.INTERNET" />
            <uses-permission-sdk-23 android:name="android.permission.CAMERA" />
            <uses-permission-sdk-m android:name="android.permission.READ_CONTACTS" />
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                "uses-permission android.permission.INTERNET",
                "uses-permission-sdk-23 android.permission.CAMERA",
                "uses-permission-sdk-m android.permission.READ_CONTACTS",
            ),
            ManifestPermissions.requested(file),
        )
    }
}
