// CaptionTextNormalizer 装机前固定样例对照验收（红蓝军锁定 5 组 + 扩展边界）——纯 JVM，不进 APK
import com.paoge.hearassist.selfcheck.CaptionTextNormalizer

fun main() {
    val n = CaptionTextNormalizer
    var pass = 0
    var fail = 0

    data class Case(val tag: String, val actual: String, val expected: String)

    val cases = listOf(
        Case("样例1", n.normalizeFinal("im testing bluetooth signal。"), "I'm testing bluetooth signal."),
        Case("样例2", n.normalizeFinal("我测试一下 Bluetooth 信号。"), "我测试一下 Bluetooth 信号。"),
        Case("样例3", n.normalizeFinal("dont worry, its fine。"), "don't worry, its fine."),
        Case("样例4", n.normalizeFinal("OK 好的 Bluetooth。"), "OK 好的 Bluetooth。"),
        Case("样例5", n.normalizeFinal("time import simple。"), "time import simple."),
        Case("P-闭合词还原", n.normalizePartial("IM TESTING BLUETOOTH SIGNAL"), "I'm TESTING BLUETOOTH SIGNAL"),
        Case("P-句尾半词跳过", n.normalizePartial("IM TESTING IM"), "I'm TESTING IM"),
        Case("P-完整词不误伤", n.normalizePartial("import"), "import"),
        Case("P-带尾空格还原", n.normalizePartial("IM "), "I'm "),
        Case("F-全大写英文", n.normalizeFinal("IM HERE NOW。"), "I'm here now."),
        Case("F-昨晨实测句", n.normalizeFinal("WHERE ARE YOU NOW？"), "Where are you now?"),
        Case("F-中文逗号后不大写", n.normalizeFinal("杰米，WE ARE YOU NOW？"), "杰米，we are you now？"),
        Case("F-歧义词放行", n.normalizeFinal("ITS WELL WERE ILL。"), "Its well were ill."),
        Case("F-ASCII逗号补空格", n.normalizeFinal("HELLO,WORLD。"), "Hello, world.")
    )

    for (c in cases) {
        val ok = c.actual == c.expected
        if (ok) pass++ else fail++
        val mark = if (ok) "PASS" else "FAIL"
        println(mark + " [" + c.tag + "] => \"" + c.actual + "\"" + (if (ok) "" else "   (期望: \"" + c.expected + "\")"))
    }
    println("========== 结果：pass=" + pass + " fail=" + fail + " ==========")
    if (fail > 0) kotlin.system.exitProcess(1)
}
