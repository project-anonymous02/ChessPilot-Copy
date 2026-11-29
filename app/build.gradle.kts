import java.net.URL
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.chesspilot"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.chesspilot"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "0.4.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

val stockfishLiteArtifacts = listOf(
    Triple("stockfish-19-lite-single.js", "https://cdn.jsdelivr.net/npm/stockfish@19.0.1/bin/stockfish-19-lite-single.js", "ccb130d7ff29408531c47d859a49f91d59d4f482d05a53eb1a3231a4f624c91a"),
    Triple("stockfish-19-lite-single.wasm", "https://cdn.jsdelivr.net/npm/stockfish@19.0.1/bin/stockfish-19-lite-single.wasm", "ee4f115bdb2d32cadf96cada104a05b5ec257d7ad6f57582190b49bc71f096de"),
    Triple("GPL-3.0.txt", "https://cdn.jsdelivr.net/npm/stockfish@19.0.1/Copying.txt", "0b383d5a63da644f628d99c33976ea6487ed89aaa59f0b3257992deac1171e6b")
)

val stockfishLiteDirectory = layout.projectDirectory.dir("src/main/assets/engine")
val downloadStockfishLite by tasks.registering {
    val outputsToVerify = stockfishLiteArtifacts.map { stockfishLiteDirectory.file(it.first) }
    outputs.files(outputsToVerify)
    doLast {
        val directory = stockfishLiteDirectory.asFile.apply { mkdirs() }
        stockfishLiteArtifacts.forEach { (name, source, expectedHash) ->
            val destination = directory.resolve(name)
            fun sha256(file: java.io.File): String = MessageDigest.getInstance("SHA-256")
                .digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            if (destination.isFile && sha256(destination) == expectedHash) return@forEach
            val temporary = directory.resolve("$name.download")
            try {
                URL(source).openStream().use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
                val actualHash = sha256(temporary)
                check(actualHash == expectedHash) {
                    "SHA-256 Stockfish tidak cocok untuk $name: $actualHash"
                }
                check(temporary.length() > 0L) { "Artifact Stockfish kosong: $name" }
                check(temporary.renameTo(destination)) { "Tidak dapat memasang artifact Stockfish: $name" }
            } finally {
                temporary.delete()
            }
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(downloadStockfishLite)
}

dependencies {
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("com.github.bhlangonijr:chesslib:1.3.7")

    testImplementation("junit:junit:4.13.2")
}
