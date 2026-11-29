import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.ArtifactCollection
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.kotlin.gradle.dsl.ExplicitApiMode
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension
import java.io.File
import java.util.Properties

/**
 * Convention for Android library modules.
 *
 * minSdk 28: StrongBox-backed Keystore and ImageDecoder.setOnHeaderDecodedListener
 * both land at API 28, so the whole repo aligns there.
 */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.library")

            group = providers.gradleProperty("walt.passes.group").get()
            version = providers.gradleProperty("walt.passes.version").get()

            extensions.configure<LibraryExtension> {
                compileSdk = 37

                defaultConfig {
                    minSdk = 28
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                    consumerProguardFiles("consumer-rules.pro")
                }

                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_17
                    targetCompatibility = JavaVersion.VERSION_17
                }

                buildFeatures {
                    aidl = false
                    shaders = false
                }

                lint {
                    checkReleaseBuilds = false
                }

                testOptions {
                    unitTests {
                        isIncludeAndroidResources = true
                        isReturnDefaultValues = true
                    }
                }
            }

            // BouncyCastle 1.85+ jars each ship META-INF/LICENSE.md;
            // exclude it from test APKs only.
            extensions.configure<LibraryAndroidComponentsExtension> {
                onVariants { variant ->
                    variant.deviceTests.values.forEach { test ->
                        test.packaging.resources.excludes.add("META-INF/LICENSE.md")
                    }
                }
            }

            // Gradle downloads Robolectric's Android jars, so a test run never fetches them itself.
            // One configuration each: in one, version conflict resolution would keep only the newest.
            val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
            val androidAll =
                listOf("sdk30", "sdk34").map { sdk ->
                    val jar = configurations.create("robolectricAndroidAll${sdk.replaceFirstChar(Char::uppercase)}") {
                        isCanBeConsumed = false
                        isTransitive = false
                    }
                    dependencies.add(jar.name, catalog.findLibrary("robolectric-android-all-$sdk").get())
                    jar.incoming.artifacts
                }
            tasks.withType<Test>().configureEach {
                jvmArgumentProviders.add(RobolectricJars(androidAll, File(temporaryDir, "robolectric-deps.properties")))
            }

            extensions.configure<KotlinAndroidProjectExtension> {
                explicitApi = ExplicitApiMode.Strict
                compilerOptions {
                    jvmTarget.set(JvmTarget.JVM_17)
                    freeCompilerArgs.addAll("-Xjvm-default=all")
                }
            }
        }
    }
}

/** Hands Robolectric the jars Gradle resolved, by coordinate; one it is not given fails the test. */
private class RobolectricJars(
    @get:Internal val artifacts: List<ArtifactCollection>,
    @get:Internal val propertiesFile: File,
) : CommandLineArgumentProvider {
    @get:Classpath
    val files: FileCollection get() = artifacts.map { it.artifactFiles }.reduce(FileCollection::plus)

    override fun asArguments(): List<String> {
        val byCoordinate = Properties()
        for (artifact in artifacts.flatten()) {
            byCoordinate[artifact.id.componentIdentifier.displayName] = artifact.file.absolutePath
        }
        propertiesFile.parentFile.mkdirs()
        propertiesFile.outputStream().use { byCoordinate.store(it, null) }
        return listOf("-Drobolectric-deps.properties=${propertiesFile.absolutePath}")
    }
}
