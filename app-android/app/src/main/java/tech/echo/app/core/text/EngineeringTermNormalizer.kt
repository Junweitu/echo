package tech.echo.app.core.text

/**
 * 通信／弱電常見英文縮寫的極輕量後處理。
 * 不呼叫模型、不上網，只修正 ASR 常見字形。
 */
object EngineeringTermNormalizer {

    fun normalize(input: String): String {
        var text = input

        text = text.replace(Regex("""(?i)\bd\s*v\s*r\b"""), "DVR")
        text = text.replace(Regex("""(?i)\bn\s*v\s*r\b"""), "NVR")
        // 繁中 Basic 在弱電語境常把 NVR 的 N 聽成 M。
        text = text.replace(Regex("""(?i)\bm\s*v\s*r\b"""), "NVR")
        text = text.replace(Regex("""(?i)\bp\s*o\s*e\b"""), "PoE")
        text = text.replace(Regex("""(?i)\bo\s*n\s*v\s*i\s*f\b"""), "ONVIF")
        text = text.replace(Regex("""(?i)\br\s*t\s*s\s*p\b"""), "RTSP")
        text = text.replace(Regex("""(?i)\bv\s*l\s*a\s*n\b"""), "VLAN")
        text = text.replace(Regex("""(?i)\bc\s*c\s*t\s*v\b"""), "CCTV")
        text = text.replace(Regex("""(?i)\bwi[ -]?fi\b"""), "Wi-Fi")

        return text
    }
}
