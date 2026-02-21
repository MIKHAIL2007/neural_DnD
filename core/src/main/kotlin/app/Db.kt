package app

import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import java.nio.file.Files
import java.nio.file.Path

object Db {
    fun init() {
        // База MVP0 локально рядом с проектом (можно поменять позже на env var)
        val dataDir: Path = Path.of("data")
        if (!Files.exists(dataDir)) Files.createDirectories(dataDir)

        val dbPath = dataDir.resolve("mvp0.sqlite").toAbsolutePath().toString()
        val jdbcUrl = "jdbc:sqlite:$dbPath"

        // 1) Миграции
        Flyway.configure()
            .dataSource(jdbcUrl, null, null)
            .locations("classpath:db/migration")
            .load()
            .migrate()

        // 2) Подключение Exposed
        Database.connect(jdbcUrl, driver = "org.sqlite.JDBC")
    }
}