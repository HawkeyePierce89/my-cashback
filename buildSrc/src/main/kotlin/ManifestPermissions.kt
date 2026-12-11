import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Reads the permissions a merged Android manifest requests. */
object ManifestPermissions {
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    /** Every element that requests a permission, whatever the API level it applies from. */
    val REQUEST_TAGS = listOf("uses-permission", "uses-permission-sdk-23", "uses-permission-sdk-m")

    /** The requested permissions in [manifest], as `tag name` strings in document order. */
    fun requested(manifest: File): List<String> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val root = factory.newDocumentBuilder().parse(manifest).documentElement
        val found = mutableListOf<String>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            val tag = node.localName ?: node.tagName
            if (tag in REQUEST_TAGS) found += "$tag ${node.getAttributeNS(ANDROID_NS, "name")}"
        }
        return found
    }
}

/** Fails when the merged release manifest requests any permission. Wired into `:androidApp:check`. */
abstract class VerifyManifestPermissions : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val stamp: RegularFileProperty

    @TaskAction
    fun verify() {
        val requested = ManifestPermissions.requested(mergedManifest.get().asFile)
        if (requested.isNotEmpty()) {
            throw GradleException(
                "The merged release manifest requests permissions; the app must request none:\n" +
                    requested.joinToString("\n") { "  - $it" },
            )
        }
        stamp.get().asFile.writeText("no permissions\n")
    }
}
