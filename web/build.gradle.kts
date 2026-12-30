import org.apache.tools.ant.taskdefs.condition.Os
import java.security.MessageDigest
import javax.inject.Inject

plugins {
    id("rikkahub.android.library")
}

val webUiDir = rootProject.layout.projectDirectory.dir("web-ui")
val webInputs = webUiDir.asFileTree.matching {
    include("app/**", "public/**", "package.json", "pnpm-lock.yaml", "pnpm-workspace.yaml")
    include("components.json", "react-router.config.ts", "tsconfig.json", "vite.config.ts", "vite-env.d.ts")
}

// 仅显式选择源码构建时使用 pnpm。隔离 React Router 输出，并绕过会改写 src/main 的 copy.ts。
abstract class BuildWebUi : DefaultTask() {
    @get:Inject abstract val fs: FileSystemOperations
    @get:Inject abstract val processes: ExecOperations
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection
    @get:OutputDirectory abstract val client: DirectoryProperty

    @TaskAction
    fun build() {
        val work = temporaryDir.resolve("web-ui")
        fs.sync {
            from(sources.asFileTree)
            into(work)
        }
        fun pnpm(vararg args: String) {
            processes.exec {
                workingDir(work)
                if (Os.isFamily(Os.FAMILY_WINDOWS)) commandLine("cmd", "/c", "pnpm", *args)
                else commandLine("pnpm", *args)
            }
        }
        pnpm("install", "--offline", "--frozen-lockfile")
        pnpm("exec", "react-router", "build")
        fs.sync {
            from(work.resolve("build/client"))
            into(client)
        }
    }
}

val buildWebUi = tasks.register<BuildWebUi>("buildWebUi") {
    group = "build"
    description = "Build web-ui from the local pnpm store for -PwebUiSource=build."
    sources.from(webInputs)
    client.set(layout.buildDirectory.dir("webUi/client"))
}

abstract class PrepareWebResources : DefaultTask() {
    @get:Inject abstract val fs: FileSystemOperations
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val bundle: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val otherResources: ConfigurableFileCollection
    @get:Input abstract val release: Property<Boolean>
    @get:OutputDirectory abstract val output: DirectoryProperty

    // 按相对路径排序，逐项拼接 UTF-8 路径、NUL 和二进制 SHA-256，覆盖懒加载分块和字体。
    private fun fingerprint(tree: FileTree): String {
        val files = sortedMapOf<String, File>()
        tree.visit { if (!isDirectory) files[relativePath.pathString] = file }
        val hash = MessageDigest.getInstance("SHA-256")
        val content = MessageDigest.getInstance("SHA-256")
        for ((path, file) in files) {
            hash.update(path.toByteArray())
            hash.update(0.toByte())
            hash.update(content.digest(file.readBytes()))
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    @TaskAction
    fun prepare() {
        fs.sync {
            from(otherResources.asFileTree)
            from(bundle) { into("static") }
            into(output)
        }
        val root = output.get().dir("static")
        val index = root.file("index.html").asFile
        check(index.isFile) { "Web UI 缺少 index.html：${bundle.get()}" }
        val assets = Regex("""["']/assets/([^"'?#]+)""").findAll(index.readText())
            .map { it.groupValues[1] }.toSet()
        check(assets.any { it.endsWith(".js") }) { "Web UI 入口未引用脚本：${bundle.get()}" }
        for (asset in assets) {
            val file = root.file("assets/$asset").asFile
            check(file.isFile && file.length() > 0) { "Web UI 缺少资源：$asset" }
        }
        if (release.get()) {
            // pnpm 10.30.3 --frozen-lockfile + react-router build；更新时一起核对源码、清单及完整产物。
            val sourceHash = fingerprint(sources.asFileTree)
            val bundleHash = fingerprint(root.asFileTree)
            check(sourceHash == "d4afce6d9a49092ba392990b361e0c760e750eb07e373f94290f2969bcf1133f") {
                "web-ui 输入已变更，请重新构建、核对并更新发布快照：web-ui=$sourceHash"
            }
            check(
                "manifest-e0ea7531.js" in assets &&
                    bundleHash == "c38765527f67b64501fa063186e419254ee5a15dca11e031de782faaa27f63ac"
            ) { "发布 Web UI 版本或完整性校验失败：static=$bundleHash" }
        }
    }
}

val mainResources = layout.projectDirectory.dir("src/main/resources")
val bundledWebDir = layout.projectDirectory.dir("web/src/main/resources/static")
val webUiSource = providers.gradleProperty("webUiSource").orElse("bundled")

android {
    namespace = "me.rerere.rikkahub.web"
    // 通过通用 AndroidSourceSet 配置，避免 AGP 9.4 对库专用类型的强转。
    // 禁用自动收集旧 static；其余 Java 资源由同一个任务保留。
    val common: com.android.build.api.dsl.CommonExtension = this
    common.sourceSets.configureEach {
        if (name == "main") resources.directories.clear()
    }

    defaultConfig {
        minSdk = 24
    }
}

androidComponents {
    onVariants { variant ->
        val isRelease = variant.buildType == "release"
        val variantName = if (variant.name == "debug") "" else variant.name.replaceFirstChar { it.uppercase() }
        val prepare = tasks.register<PrepareWebResources>("prepare${variantName}WebResources") {
            release.set(isRelease)
            otherResources.from(mainResources.asFileTree.matching { exclude("static/**", ".gitignore") })
            if (isRelease) {
                sources.from(webInputs)
                // Gradle 默认忽略输出目录中新加的文件，发布前始终同步并校验。
                outputs.upToDateWhen { false }
            }
            // CI 使用 -x :web:buildWebUi，发布校验必须独立于该任务。
            when (if (isRelease) "bundled" else webUiSource.get()) {
                "bundled" -> bundle.set(bundledWebDir)
                "local" -> bundle.set(mainResources.dir("static"))
                "build" -> bundle.set(buildWebUi.flatMap { it.client })
                else -> error("webUiSource 必须为 bundled、local 或 build")
            }
        }
        checkNotNull(variant.sources.resources).addGeneratedSourceDirectory(prepare, PrepareWebResources::output)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    // ktor server
    implementation(libs.ktor.server.default.headers)
    implementation(libs.ktor.server.conditional.headers)
    implementation(libs.ktor.server.compression)
    implementation(libs.ktor.server.cors)
    api(libs.ktor.server.auth)
    api(libs.ktor.server.auth.jwt)
    api(libs.ktor.server.core)
    implementation(libs.ktor.server.host.common)
    api(libs.ktor.server.content.negotiation)
    api(libs.ktor.server.status.pages)
    api(libs.ktor.server.sse)
    api(libs.ktor.server.cio)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
