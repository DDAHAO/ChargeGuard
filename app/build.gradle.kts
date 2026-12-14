import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    jacoco
}

// jacoco 是构建/测试插件，不进 APK，不受 02 文档 §6 运行时依赖白名单约束
jacoco {
    toolVersion = "0.8.12"
}

android {
    namespace = "com.chargeguard"
    compileSdk = 35
    // 本机 SDK 手动安装，固定 build-tools 版本（与 sdkmanager 安装的 35.0.0 对齐）
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.chargeguard"
        minSdk = 26
        targetSdk = 35
        // P10-a 定版：版本号固定为 1 / 1.0.0（正式签名与真机 smoke 归 P10-b）
        versionCode = 1
        versionName = "1.0.0"
        // 仅中文，见 02 文档 §6
        resourceConfigurations += "zh"
    }

    buildTypes {
        debug {
            // 单测覆盖率采集（P1 验收：domain 分支覆盖 100%）
            enableUnitTestCoverage = true
        }
        release {
            // P10-a：R8 + 资源压缩只用于验证体积口径。本轮用 debug keystore 签 release
            // 仅为跑静态检查与测体积；正式签名密钥由 P10-b 生成并保管（本轮不生成、不落任何含密码文件）。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // P6 设置页版本行读 BuildConfig.VERSION_NAME（AGP 8 起默认关闭，需显式开启）
        buildConfig = true
    }

    lint {
        abortOnError = true
        // P10-a：定向忽略自适应图标目录的 ObsoleteSdkInt 误报（见 app/lint.xml）
        lintConfig = file("lint.xml")
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    testOptions {
        unitTests {
            // P6 截图取证：Robolectric 需要 Android 资源（Roborazzi 走 @GraphicsMode(NATIVE)）
            isIncludeAndroidResources = true
            all {
                it.extensions.configure<JacocoTaskExtension> {
                    isIncludeNoLocationClasses = true
                    // JDK 17 类文件在 jacoco 0.8.12 下需排除 jdk.internal.*
                    excludes = listOf("jdk.internal.*")
                }
                // Robolectric 的下载锁与 android-all 缓存不能写用户主目录（沙箱拒绝），改到 D:/Android；
                // 仓库也走阿里云镜像（本机无法直连 repo1.maven.org）
                it.systemProperty("user.home", "D:/Android/robolectric-home")
                it.systemProperty("robolectric.dependency.repo.id", "aliyun-central")
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven.aliyun.com/repository/central"
                )
                // 只有显式 -PcaptureScreenshots 时才真正写图；日常跑测不产生截图文件
                if (project.hasProperty("captureScreenshots")) {
                    it.systemProperty("roborazzi.test.record", "true")
                }
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// 运行时依赖白名单见 02 文档 §6；任何新增依赖须先改文档（tools/check-no-network.sh 会校验）
dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    // P3 通知 setSilent(true) 需要 NotificationCompat（AndroidX 官方，02 文档 §6 白名单内）
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    // P2 前台服务与节拍调度用（02 文档 §6 白名单内）
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // P5 设置持久化（02 文档 §6 白名单内、tools/check-no-network.sh 白名单已含）
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // 测试侧依赖（02 文档 §6 白名单内：junit / compose-ui-test-junit4 / robolectric / roborazzi）
    testImplementation("junit:junit:4.13.2")
    // P6：无设备时的唯一可接受视觉证据（仅 testImplementation，不进 APK）
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.32.2")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.32.2")
    // Robolectric 跑 Compose 需要一个宿主 Activity（debug 变体专用，不进 release 包）
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// ---------------------------------------------------------------- 覆盖率

val coverageClassTree = fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
    // 覆盖率口径 = P1 交付的纯逻辑层（domain/**）；UI/主题/EventLog 属 P0 与后续阶段
    include("com/chargeguard/domain/**")
    // 仅排除 AGP 自动生成的类（无业务分支）
    exclude("**/R.class", "**/R\$*.class", "**/BuildConfig.class")
}

val coverageExecData = fileTree(layout.buildDirectory) {
    include("outputs/unit_test_code_coverage/debugUnitTest/*.exec")
}

tasks.register<JacocoReport>("jacocoTestReport") {
    group = "verification"
    description = "生成 domain 单元测试覆盖率报告（HTML + XML）"
    dependsOn("testDebugUnitTest")
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
    sourceDirectories.setFrom(files("src/main/java"))
    classDirectories.setFrom(coverageClassTree)
    executionData.setFrom(coverageExecData)
}

// 分支覆盖 100% 硬门槛：低于阈值即构建失败（不允许调低）
tasks.register<JacocoCoverageVerification>("jacocoVerifyDomain") {
    group = "verification"
    description = "domain 分支覆盖必须 100%"
    dependsOn("jacocoTestReport")
    sourceDirectories.setFrom(files("src/main/java"))
    classDirectories.setFrom(coverageClassTree)
    executionData.setFrom(coverageExecData)
    violationRules {
        rule {
            element = "BUNDLE"
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "1.0".toBigDecimal()
            }
        }
    }
}

// ---------------------------------------------------------------- AudioPlan 覆盖率（P3 契约）

val audioPlanClassTree = fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
    include("com/chargeguard/platform/AudioPlan.class", "com/chargeguard/platform/AudioPlan$*.class")
}

tasks.register<JacocoReport>("jacocoAudioPlanReport") {
    group = "verification"
    description = "生成 AudioPlan（纯播报计划）单元测试覆盖率报告，P3 单独口径"
    dependsOn("testDebugUnitTest")
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
    sourceDirectories.setFrom(files("src/main/java"))
    classDirectories.setFrom(audioPlanClassTree)
    executionData.setFrom(coverageExecData)
}

tasks.named("check") {
    dependsOn("jacocoVerifyDomain")
}