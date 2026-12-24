gradle.buildFinished {
    val failure = this.failure
    if (failure != null) {
        var e: Throwable? = failure
        val sb = StringBuilder()
        while (e != null) {
            sb.append(e.message ?: e.toString()).append(" | ")
            e = e.cause
        }
        println("::error::" + sb.toString().replace("\n", " ").take(900))
    }
}
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}
