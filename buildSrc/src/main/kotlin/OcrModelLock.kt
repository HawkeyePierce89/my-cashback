import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.security.MessageDigest

/** One model file pinned in `androidApp/ocr-models.lock`. */
data class OcrModel(
    val name: String,
    val url: String,
    val sha256: String,
    val size: Long,
    val license: String,
)

/**
 * The lock file of the bundled OCR models: one `[file name]` section per model, followed by
 * `key = value` lines for [FIELDS], all required. Blank lines and `#` comments are ignored.
 * `tools/models/fetch-paddle-models.sh` reads the same format.
 */
object OcrModelLock {
    val FIELDS = listOf("url", "sha256", "size", "license")
    private val SHA256 = Regex("[0-9a-f]{64}")

    /** Parses [text]; throws [IllegalArgumentException] naming the line or model at fault. */
    fun parse(text: String): List<OcrModel> {
        val sections = linkedMapOf<String, MutableMap<String, String>>()
        var current: MutableMap<String, String>? = null
        text.lines().forEachIndexed { index, raw ->
            val line = raw.trim()
            val where = "line ${index + 1}"
            when {
                line.isEmpty() || line.startsWith("#") -> Unit
                line.startsWith("[") -> {
                    require(line.endsWith("]") && line.length > 2) { "$where: malformed section header '$line'" }
                    val name = line.substring(1, line.length - 1).trim()
                    require(name.isNotEmpty() && '/' !in name && '\\' !in name) { "$where: bad file name '$name'" }
                    require(name !in sections) { "$where: '$name' is listed twice" }
                    current = mutableMapOf<String, String>().also { sections[name] = it }
                }
                else -> {
                    val fields = requireNotNull(current) { "$where: '$line' is outside a [file name] section" }
                    val separator = line.indexOf('=')
                    require(separator > 0) { "$where: expected 'key = value', got '$line'" }
                    val key = line.substring(0, separator).trim()
                    val value = line.substring(separator + 1).trim()
                    require(key in FIELDS) { "$where: unknown key '$key'" }
                    require(key !in fields) { "$where: '$key' is set twice" }
                    require(value.isNotEmpty()) { "$where: '$key' is empty" }
                    fields[key] = value
                }
            }
        }
        require(sections.isNotEmpty()) { "the lock lists no models" }
        return sections.map { (name, fields) ->
            for (field in FIELDS) require(field in fields) { "$name: missing field '$field'" }
            val sha256 = fields.getValue("sha256")
            require(SHA256.matches(sha256)) { "$name: sha256 must be 64 lowercase hex digits, got '$sha256'" }
            val size = fields.getValue("size").toLongOrNull()
            require(size != null && size > 0) { "$name: size must be a positive byte count, got '${fields["size"]}'" }
            OcrModel(name, fields.getValue("url"), sha256, size, fields.getValue("license"))
        }
    }

    /**
     * Checks the files in [dir] against [models]: each must exist with the pinned size and SHA-256,
     * and [dir] must hold no other `.onnx` file. Returns one message per problem; empty when all match.
     */
    fun verify(dir: File, models: List<OcrModel>): List<String> {
        val problems = mutableListOf<String>()
        for (model in models) {
            val file = File(dir, model.name)
            if (!file.isFile) {
                problems += "${model.name}: missing (run tools/models/fetch-paddle-models.sh)"
                continue
            }
            val size = file.length()
            if (size != model.size) {
                problems += "${model.name}: $size bytes, the lock expects ${model.size}"
                continue
            }
            val sha256 = sha256(file)
            if (sha256 != model.sha256) {
                problems += "${model.name}: sha256 $sha256, the lock expects ${model.sha256}"
            }
        }
        val pinned = models.map { it.name }.toSet()
        dir.listFiles { file -> file.isFile && file.name.endsWith(".onnx") && file.name !in pinned }
            ?.sortedBy { it.name }
            ?.forEach { problems += "${it.name}: not listed in the lock" }
        return problems
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Checks the committed OCR models against the lock, offline. Runs before every Android build. */
abstract class VerifyOcrModels : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lockFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val modelsDir: DirectoryProperty

    /** Written on success, so the check is up to date until the lock or a model changes. */
    @get:OutputFile
    abstract val stamp: RegularFileProperty

    @TaskAction
    fun verify() {
        val lock = lockFile.get().asFile
        val models = try {
            OcrModelLock.parse(lock.readText())
        } catch (e: IllegalArgumentException) {
            throw GradleException("${lock.name}: ${e.message}", e)
        }
        val problems = OcrModelLock.verify(modelsDir.get().asFile, models)
        if (problems.isNotEmpty()) {
            throw GradleException("The OCR models do not match ${lock.name}:\n" + problems.joinToString("\n") { "  - $it" })
        }
        stamp.get().asFile.writeText(models.joinToString("\n", postfix = "\n") { "${it.name} ${it.sha256} ${it.size}" })
    }
}
