import java.security.SecureRandom
import java.util.Base64
import java.util.Properties
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.phoneshare.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.phoneshare.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 67
        versionName = "0.5-call-camlost1-tv2f"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // 固定签名：CI 通过环境变量提供密钥；本地无环境变量时回退 debug，避免本地构建失败
    signingConfigs {
        create("phoneshare") {
            val ksPath = System.getenv("KEYSTORE_FILE") ?: "${rootProject.projectDir}/app/phoneshare.keystore"
            val ksFile = file(ksPath)
            val storePass = System.getenv("KEYSTORE_PASSWORD")
            val alias = System.getenv("KEY_ALIAS")
            val keyPass = System.getenv("KEY_PASSWORD")
            if (ksFile.isFile && !storePass.isNullOrBlank() && !alias.isNullOrBlank() && !keyPass.isNullOrBlank()) {
                storeFile = ksFile
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }
    buildTypes {
        getByName("debug") {
            val ps = signingConfigs.getByName("phoneshare")
            if (ps.storeFile != null && ps.storeFile!!.isFile) {
                signingConfig = ps
            }
        }
        getByName("release") {
            val ps = signingConfigs.getByName("phoneshare")
            if (ps.storeFile != null && ps.storeFile!!.isFile) {
                signingConfig = ps
            }
            isMinifyEnabled = false
        }
    }

}

// 电视版账号密文：编译时自动把明文账号转成密文，写入 assets/tv_account.b64。
// 明文只放在下面两个位置之一（按顺序找第一个存在的），不会被打进 APK：
//   1) <工程根目录>/tv_account.properties
//   2) <用户目录>/.phoneshare/tv_account.properties   （推荐：在工程目录之外，打包 / 上传工程时不会带上）
// 文件内容（UTF-8，键值各一行）：
//   name=内置账号名
//   apw=账号密码
//   pass=聊天的登录口令   （必须和服务器的登录口令完全一致：电视既用它解开这份密文，也把它当作登录口令发给服务器）
// 服务器的登录口令改了，要把这里的 pass 一并改掉并重新编译，否则新装的电视解得开密文也登录不上。
// 找不到文件就什么都不做，保留现有的 tv_account.b64（比如手工生成的）。
// 算法与 TvAccountCrypto / tools/make_tv_account.py 完全一致：PBKDF2-HMAC-SHA256（120000 次）+ AES-256-GCM。
val genTvAccount = tasks.register("genTvAccount") {
    doLast {
        val candidates = listOf(
            rootProject.file("tv_account.properties"),
            File(System.getProperty("user.home") ?: "", ".phoneshare/tv_account.properties")
        )
        val src = candidates.firstOrNull { it.isFile }
        if (src == null) {
            logger.lifecycle("genTvAccount: 没找到 tv_account.properties，保留现有 tv_account.b64")
            return@doLast
        }
        val props = Properties()
        src.reader(Charsets.UTF_8).use { props.load(it) }
        val name = props.getProperty("name")?.trim().orEmpty()
        val apw = props.getProperty("apw").orEmpty()
        val pass = props.getProperty("pass").orEmpty()
        if (name.isEmpty() || apw.isEmpty() || pass.isEmpty()) {
            logger.warn("WARNING: " + src.path + " 里 name / apw / pass 没填全，已跳过生成")
            return@doLast
        }
        fun jsonStr(v: String): String {
            val b = StringBuilder("\"")
            for (ch in v) {
                when {
                    ch == '"' -> b.append("\\\"")
                    ch == '\\' -> b.append("\\\\")
                    ch.code < 0x20 -> b.append(String.format("\\u%04x", ch.code))
                    else -> b.append(ch)
                }
            }
            return b.append('"').toString()
        }
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pass.toCharArray(), salt, 120000, 256)).encoded
        val plain = ("{\"name\":" + jsonStr(name) + ",\"apw\":" + jsonStr(apw) + "}").toByteArray(Charsets.UTF_8)
        val enc = Cipher.getInstance("AES/GCM/NoPadding")
        enc.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val ct = enc.doFinal(plain)
        // 自检：立刻用同一口令解一遍，对不上就让构建失败，避免打出一个解不开的包
        val dec = Cipher.getInstance("AES/GCM/NoPadding")
        dec.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        if (!dec.doFinal(ct).contentEquals(plain)) {
            throw GradleException("genTvAccount: 自检失败，没有写出 tv_account.b64")
        }
        val b64 = Base64.getEncoder()
        val blob = "{\"v\":1,\"salt\":\"" + b64.encodeToString(salt) + "\",\"iv\":\"" + b64.encodeToString(iv) +
            "\",\"ct\":\"" + b64.encodeToString(ct) + "\"}"
        val out = file("src/main/assets/tv_account.b64")
        out.parentFile.mkdirs()
        out.writeText(blob, Charsets.UTF_8)
        logger.lifecycle("genTvAccount: 已从 " + src.path + " 生成 tv_account.b64（账号名 " + name + "）")
    }
}

// 电视版账号密文：为空时给出明确警告（同一个 APK 也给手机用，所以不让构建失败）。
val checkTvAccount = tasks.register("checkTvAccount") {
    dependsOn(genTvAccount)
    doLast {
        val f = file("src/main/assets/tv_account.b64")
        if (!f.exists() || f.readText().trim().isEmpty()) {
            val msg = "tv_account.b64 为空：电视版没有内置账号密文，首次登录只能在登录页手动导入。请把明文账号写进 tv_account.properties（见 tv_account.properties.example）让构建自动生成，或用 tools/make_tv_account.py 手工生成后放进 app/src/main/assets/tv_account.b64"
            logger.warn("WARNING: " + msg)
        }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(checkTvAccount) }

dependencies {
    implementation("io.github.webrtc-sdk:android:125.6422.06.1")
    // 旧壳 NotificationCompat 等（任务包5允许的唯一新增依赖）
    implementation("androidx.core:core:1.12.0")
    // 扫码连接：离线二维码扫描（ZXing，不依赖 Google 服务，华为等无 GMS 机型也能用）。minSdk 26 满足它的最低要求（24）
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}
