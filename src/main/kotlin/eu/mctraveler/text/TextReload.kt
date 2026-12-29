package eu.mctraveler.text

import eu.mctraveler.MCTraveler
import eu.mctraveler.command.CommandTree
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.CompletableFuture
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands

/**
 * `/reload` also fetches the text files from the repository's main branch and applies them.
 *
 * A downloaded copy is kept in `mctraveler/text/` so a restart does not bring old wording
 * back. It belongs to the build it was downloaded on: a build with different built-in text
 * drops it.
 */
object TextReload {

    private const val BASE_URL =
        "https://raw.githubusercontent.com/Vaalley/conduit/main/src/main/resources/mctraveler/"

    private const val STAMP = "build.txt"

    /** Where a text file comes from; a test replaces this to stay off the network. */
    @Volatile
    var fetch: (Lang.Source) -> CompletableFuture<String> = ::download

    fun register() {
        restore(directory())
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            val vanilla = dispatcher.root.getChild("reload") ?: return@register
            CommandTree.removeRootCommands(dispatcher, "reload")
            dispatcher.register(
                Commands.literal("reload")
                    .requires(vanilla.requirement)
                    .executes { context ->
                        reload(context.source)
                        // Vanilla's own reload of the data packs still runs.
                        vanilla.command.run(context)
                    },
            )
        }
    }

    /** Downloads both files and applies them, telling [source] how it went. */
    fun reload(source: CommandSourceStack, directory: Path = directory()) {
        val server = source.server
        val downloads = Lang.Source.entries.associateWith { fetch(it) }
        CompletableFuture.allOf(*downloads.values.toTypedArray()).whenComplete { _, failure ->
            server.execute {
                if (failure != null) {
                    val cause = failure.cause ?: failure
                    MCTraveler.LOGGER.warn("Could not download the text files", cause)
                    source.sendFailure(Lang.error("reload.download-failed", "reason" to (cause.message ?: cause.javaClass.simpleName)))
                    return@execute
                }
                val files = downloads.mapValues { it.value.join() }
                try {
                    val unknown = Lang.apply(files)
                    if (unknown.isNotEmpty()) MCTraveler.LOGGER.warn("Unused text keys: {}", unknown.joinToString())
                } catch (invalid: TextFile.Invalid) {
                    source.sendFailure(Lang.error("reload.invalid", "reason" to invalid.message))
                    return@execute
                }
                try {
                    keep(directory, files)
                } catch (error: Exception) {
                    MCTraveler.LOGGER.warn("Could not keep the downloaded text; a restart will lose it", error)
                }
                source.sendSuccess({ Lang.success("reload.done") }, true)
            }
        }
    }

    fun keep(directory: Path, files: Map<Lang.Source, String>) {
        Files.createDirectories(directory)
        for ((source, content) in files) write(directory.resolve(source.fileName), content)
        write(directory.resolve(STAMP), buildStamp())
    }

    /** Applies the copy kept by an earlier [reload], if it was made on this build. */
    fun restore(directory: Path) {
        val stamp = directory.resolve(STAMP)
        if (Files.notExists(stamp)) return
        try {
            if (Files.readString(stamp) != buildStamp()) {
                MCTraveler.LOGGER.info("This build has new text; the downloaded copy is no longer used")
                Files.delete(stamp)
                return
            }
            Lang.apply(Lang.Source.entries.associateWith { Files.readString(directory.resolve(it.fileName)) })
        } catch (error: Exception) {
            MCTraveler.LOGGER.warn("Could not read the downloaded text; using the built-in text", error)
        }
    }

    private fun write(file: Path, content: String) {
        val staging = file.resolveSibling("${file.fileName}.tmp")
        Files.writeString(staging, content)
        Files.move(staging, file, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Identifies the text built into this jar. */
    private fun buildStamp(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (source in Lang.Source.entries) {
            digest.update(Lang.bundledContent(source).replace("\r\n", "\n").toByteArray())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun directory(): Path = FabricLoader.getInstance().gameDir.resolve("mctraveler").resolve("text")

    private val client: HttpClient by lazy {
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    }

    private fun download(source: Lang.Source): CompletableFuture<String> {
        val request = HttpRequest.newBuilder(URI.create(BASE_URL + source.fileName))
            .timeout(Duration.ofSeconds(15))
            .header("User-Agent", "conduit-mod")
            .build()
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply { response ->
            check(response.statusCode() == 200) { "${source.fileName}: HTTP ${response.statusCode()}" }
            response.body()
        }
    }
}
