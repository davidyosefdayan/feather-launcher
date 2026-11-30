import org.gradle.process.ExecOperations
import javax.inject.Inject

// The keyboard: T9 on the number keys and touch typing, in one. It uses the typing core for
// letters and words, and knows nothing about the launcher; the app plugs in what it needs
// (shortcuts for held keys, contact names, colors) through KeyboardHost.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.featherlauncher.keyboard"
    compileSdk = 37

    defaultConfig {
        minSdk = 30
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":typing"))
}

/** Packs the word lists in dictionaries/ into the keyboard's word list files (dict/en.dict). */
abstract class CompileDictionaries @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Classpath abstract val tool: ConfigurableFileCollection
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val wordLists: DirectoryProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun compile() {
        val out = output.get().dir("dict").asFile
        out.deleteRecursively()
        exec.javaexec {
            classpath = tool
            mainClass.set("app.featherlauncher.typing.DictionaryCompiler")
            maxHeapSize = "2g"
            args(wordLists.get().asFile.absolutePath, out.absolutePath)
        }
    }
}

val dictionaryTool: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}
dependencies { dictionaryTool(project(":typing")) }

val compileDictionaries = tasks.register<CompileDictionaries>("compileDictionaries") {
    tool.from(dictionaryTool)
    wordLists.set(layout.projectDirectory.dir("dictionaries"))
}

/**
 * Updates the blocked words from the readable list, which is kept privately in
 * setup/blocked-words.txt (beside the release key), not in git: writes their scrambled form
 * (dictionaries/blocked.hashes) and takes them out of the word lists, so the words themselves
 * never appear in the code. Run by hand after changing the list.
 */
abstract class UpdateBlockedWords @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Classpath abstract val tool: ConfigurableFileCollection
    @get:Internal abstract val readable: RegularFileProperty
    @get:Internal abstract val wordLists: DirectoryProperty

    @TaskAction
    fun update() {
        val list = readable.get().asFile
        require(list.exists()) { "setup/blocked-words.txt isn't here. It's kept privately, beside the release key." }
        val folder = wordLists.get().asFile
        for (command in listOf(listOf("hash", list.path, File(folder, "blocked.hashes").path), listOf("clean", list.path, folder.path))) {
            exec.javaexec {
                classpath = tool
                mainClass.set("app.featherlauncher.typing.Blocklist")
                maxHeapSize = "2g"
                args(command)
            }
        }
    }
}

tasks.register<UpdateBlockedWords>("updateBlockedWords") {
    tool.from(dictionaryTool)
    readable.set(rootProject.layout.projectDirectory.file("setup/blocked-words.txt"))
    wordLists.set(layout.projectDirectory.dir("dictionaries"))
    outputs.upToDateWhen { false }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(compileDictionaries, CompileDictionaries::output)
    }
}
