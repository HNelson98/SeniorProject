plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.android") version "2.2.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
    id("org.jlleitschuh.gradle.ktlint") version "12.1.2" apply false
}

// This project lives in OneDrive, which locks files while it syncs them and makes
// builds fail with "Unable to delete directory ...\build\...". On Windows, keep all
// build output in %LOCALAPPDATA%\UrbanSafe-build instead (never synced).
System.getenv("LOCALAPPDATA")?.let { localAppData ->
    allprojects {
        layout.buildDirectory.set(file("$localAppData/UrbanSafe-build/${project.name}"))
    }
}
