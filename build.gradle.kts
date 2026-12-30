plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

val appVersionName = "1.0.1"
val appVersionCode = 2

extra.set("appVersionName", appVersionName)
extra.set("appVersionCode", appVersionCode)

tasks.register("printAppVersion") {
    val vName = appVersionName
    val vCode = appVersionCode
    doLast {
        println("VERSION_NAME=$vName")
        println("VERSION_CODE=$vCode")
    }
}
