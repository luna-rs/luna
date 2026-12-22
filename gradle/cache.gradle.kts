import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.zip.ZipFile

// The revision 377 cache is not in the repository. installCache puts it in data/game/cache when it is missing, so a
// fresh clone can run the server and its tests without a manual download. By default it downloads the cache that CI
// and the Docker image use and checks its SHA-256. To install your own, pass -PcacheZip=path/to/cache.zip, or pass
// -PcacheUrl=... together with -PcacheSha256=... for another download. A complete cache is left alone, so delete
// data/game/cache first to switch caches, also after the defaults below have changed. When any store is missing, all six are installed again.
val installCache = tasks.register("installCache") {
    group = "luna"
    description = "Installs the revision 377 cache into data/game/cache when it is missing."

    val defaultUrl = "https://seaweed.kraken-plugins.com/luna-static/cache/b3c6dc25eb9a/luna-cache.zip"
    val defaultSha256 = "b3c6dc25eb9a83eb721cdf571c881b73fae09fea2d60392ba05b0b5c6967e147"
    val stores = listOf("main_file_cache.dat") + (0..4).map { "main_file_cache.idx$it" }

    val projectDirectory = layout.projectDirectory.asFile
    val cacheDirectory = projectDirectory.toPath().resolve("data/game/cache")
    val workDirectory = layout.buildDirectory.dir("tmp/installCache")
    val localZip = providers.gradleProperty("cacheZip")
    val customUrl = providers.gradleProperty("cacheUrl")
    val customSha256 = providers.gradleProperty("cacheSha256")
    val offline = gradle.startParameter.isOffline

    doNotTrackState("The cache is installed once and then left alone.")
    onlyIf("a cache store is missing from data/game/cache") {
        stores.any { !Files.isRegularFile(cacheDirectory.resolve(it)) }
    }

    doLast {
        val work = Files.createDirectories(workDirectory.get().asFile.toPath())
        val archive: Path
        if (localZip.isPresent) {
            val file = File(localZip.get())
            archive = (if (file.isAbsolute) file else projectDirectory.resolve(localZip.get())).toPath()
            if (!Files.isRegularFile(archive)) {
                throw GradleException("-PcacheZip does not point to a file: $archive")
            }
        } else {
            if (customUrl.isPresent != customSha256.isPresent) {
                throw GradleException("Pass -PcacheUrl and -PcacheSha256 together.")
            }
            val url = customUrl.getOrElse(defaultUrl)
            val expected = customSha256.getOrElse(defaultSha256).lowercase()
            if (offline) {
                throw GradleException(
                    "The revision 377 cache is missing and Gradle is offline. Run once without --offline, " +
                            "or pass -PcacheZip=path/to/cache.zip."
                )
            }

            archive = work.resolve("cache.zip")
            Files.deleteIfExists(archive)
            logger.lifecycle("Downloading the revision 377 cache from {}", url)
            try {
                val request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(10)).GET().build()
                val client = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(Duration.ofSeconds(30))
                    .build()
                val status = try {
                    client.send(request, HttpResponse.BodyHandlers.ofFile(archive)).statusCode()
                } finally {
                    // The client is only closeable from Java 21 on, and this script should still compile on 17.
                    (client as? AutoCloseable)?.close()
                }
                if (status != 200) {
                    throw IOException("the server answered with status $status")
                }
            } catch (failure: Exception) {
                Files.deleteIfExists(archive)
                if (failure is InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                throw GradleException(
                    "Could not download the revision 377 cache from $url (${failure.message}). Check your " +
                            "connection, or download a cache yourself and pass -PcacheZip=path/to/cache.zip.",
                    failure
                )
            }

            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(archive).use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = HexFormat.of().formatHex(digest.digest())
            if (actual != expected) {
                Files.deleteIfExists(archive)
                throw GradleException("The downloaded cache has SHA-256 $actual, expected $expected.")
            }
        }

        // Stores are matched by file name, so an archive that wraps them in a folder works too.
        val staging = Files.createDirectories(work.resolve("stores"))
        val found = mutableSetOf<String>()
        ZipFile(archive.toFile()).use { zip ->
            for (entry in zip.entries()) {
                val name = entry.name.replace('\\', '/').substringAfterLast('/')
                if (entry.isDirectory || name !in stores) {
                    continue
                }
                if (!found.add(name)) {
                    throw GradleException("The cache ZIP holds more than one $name.")
                }
                zip.getInputStream(entry).use { input ->
                    Files.copy(input, staging.resolve(name), StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
        val missing = stores - found
        if (missing.isNotEmpty()) {
            throw GradleException("The cache ZIP is missing ${missing.joinToString()}.")
        }

        Files.createDirectories(cacheDirectory)
        for (store in stores) {
            Files.move(staging.resolve(store), cacheDirectory.resolve(store), StandardCopyOption.REPLACE_EXISTING)
        }
        if (!localZip.isPresent) {
            Files.deleteIfExists(archive)
        }
        logger.lifecycle("Installed the revision 377 cache in {}", cacheDirectory)
    }
}

// Everything that starts the server or reads world data needs the cache in place first.
tasks.named { it in setOf("run", "test", "renderWebWalkMap", "renderDashboardMap") }.configureEach {
    dependsOn(installCache)
}
