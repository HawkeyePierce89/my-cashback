package ws.karmanov.mycashback.data

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.nio.file.Files
import java.util.Properties

private fun foreignKeysOn(): Properties = Properties().apply { put("foreign_keys", "true") }

/** A temporary directory for the file databases of this test run, deleted with its files at exit. */
private val testDirectory: File by lazy {
    Files.createTempDirectory("cashback-test").toFile().also { directory ->
        Runtime.getRuntime().addShutdownHook(Thread { directory.deleteRecursively() })
    }
}

/** JDBC in memory, on a single connection. */
actual fun inMemoryDriver(): SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, foreignKeysOn())

actual fun fileDriver(name: String): SqlDriver =
    JdbcSqliteDriver("jdbc:sqlite:${File(testDirectory, name).absolutePath}", foreignKeysOn())
