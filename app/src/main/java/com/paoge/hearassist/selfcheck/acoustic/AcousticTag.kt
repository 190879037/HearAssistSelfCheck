package com.paoge.hearassist.selfcheck.acoustic

/**
 * 声场标签：一份纪要里每个发言人「在哪儿」，必须来自物理测量，不能来自猜测。
 *
 * 铁律（泡哥 2026-12-05 定）：手机竖着拿、两麦等距时，能量差不足就老实打 OMNI。
 * 宁可说「不知道在哪儿」，也不许用软件编一个方位 —— 那是牛头不对马嘴的源头。
 */
enum class AcousticTag(val code: String, val label: String) {
    NEAR_LEFT("near_left", "左侧·近场"),
    NEAR_RIGHT("near_right", "右侧·近场"),
    NEAR_MID("near_mid", "正前·近场"),
    FAR("far_field", "远场"),
    OMNI("omnidirectional", "全向（方位不可辨）"),
    TELEPHONY("telephony", "通话下行/远程"),
    UNKNOWN("unknown", "未判定");

    companion object {
        fun of(code: String): AcousticTag = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}
