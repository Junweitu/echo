package tech.echo.app.core.text

/**
 * 通信／弱電常見英文縮寫的極輕量後處理。
 *
 * 重點：
 * - 不呼叫模型、不上網，幾乎沒有額外耗電。
 * - 不使用 Unicode \b；中文與英文都被視為 word character 時，
 *   「確認nvr」「poe交換器」會漏掉。這裡改用 ASCII 字母數字邊界。
 * - 只對已知工程縮寫與實機已觀察到的錯誤做保守修正。
 */
object EngineeringTermNormalizer {

    fun normalize(input: String): String {
        var text = input

        // 實機觀察：語音「DVR、PoE交換器」偶爾會黏成 dvrpl、dvrple 等字串。
        // 只在後面緊接「交換器／交換機」時修正，避免誤改一般英文。
        text = text.replace(
            Regex("""(?i)(?<![A-Za-z0-9])d\s*v\s*r\s*p\s*[l1i](?:\s*e)?(?![A-Za-z0-9])(?=\s*交換(?:器|機))"""),
            "DVR、PoE",
        )
        text = text.replace(
            Regex("""(?i)(?<![A-Za-z0-9])d\s*v\s*r\s*p\s*o\s*e(?![A-Za-z0-9])"""),
            "DVR、PoE",
        )

        text = replaceAsciiToken(text, """d\s*v\s*r""", "DVR")
        text = replaceAsciiToken(text, """n\s*v\s*r""", "NVR")
        // 繁中 Basic 在弱電語境常把 NVR 的 N 聽成 M。
        text = replaceAsciiToken(text, """m\s*v\s*r""", "NVR")
        text = replaceAsciiToken(text, """p\s*o\s*e""", "PoE")
        text = replaceAsciiToken(text, """o\s*n\s*v\s*i\s*f""", "ONVIF")
        text = replaceAsciiToken(text, """r\s*t\s*s\s*p""", "RTSP")
        text = replaceAsciiToken(text, """v\s*l\s*a\s*n""", "VLAN")
        text = replaceAsciiToken(text, """c\s*c\s*t\s*v""", "CCTV")
        text = replaceAsciiToken(text, """r\s*j\s*4\s*5""", "RJ45")
        text = replaceAsciiToken(text, """d\s*h\s*c\s*p""", "DHCP")
        text = replaceAsciiToken(text, """d\s*n\s*s""", "DNS")
        text = replaceAsciiToken(text, """v\s*p\s*n""", "VPN")
        text = replaceAsciiToken(text, """l\s*a\s*n""", "LAN")
        text = replaceAsciiToken(text, """w\s*a\s*n""", "WAN")
        text = replaceAsciiToken(text, """u\s*p\s*s""", "UPS")
        text = replaceAsciiToken(text, """i\s*p""", "IP")
        text = replaceAsciiToken(text, """a\s*p""", "AP")

        text = text.replace(
            Regex("""(?i)(?<![A-Za-z0-9])wi[ -]?fi(?![A-Za-z0-9])"""),
            "Wi-Fi",
        )

        // K100 實機：PoE 被辨識為 po一，只在交換設備語境修正。
        text = text.replace(
            Regex("""(?i)(?<![A-Za-z0-9])p\s*o\s*一(?=\s*交換(?:器|機))"""),
            "PoE",
        )

        // DHCP 後的 dna 為實機觀察到的近音錯誤；只在設定語境修正。
        // 若原稿漏掉 VLAN 等整個詞彙，不憑固定稿件補入。
        text = text.replace(
            Regex("""(?i)(?<![A-Za-z0-9])(DHCP)\s*[、，,]?\s*dna(?![A-Za-z0-9])(?=\s*的?設定(?:是否|正確|有誤))"""),
            "$1、DNS",
        )

        // 只在網路配置的明確語境中校正近音縮寫，不全域替換 DMS / VN。
        text = text.replace(
            Regex("""(?i)(?<![A-Za-z0-9])(DHCP)\s*[、，,]?\s*dms(?![A-Za-z0-9])(?=\s*(?:和|及|與|、)\s*(?:VLAN|vn)\s*的?設定)"""),
            "$1、DNS",
        )
        text = text.replace(
            Regex("""(?i)(?<![A-Za-z0-9])(DHCP\s*[、，,]?\s*DNS\s*(?:和|及|與|、)\s*)vn(?![A-Za-z0-9])(?=\s*的?設定)"""),
            "$1VLAN",
        )

        // NVR 連線到 IP 攝影機的明確語境，避免誤改一般的「設定機」。
        text = text.replace(
            Regex("""(?i)(?<![A-Za-z0-9])(NVR[^。！？\n]{0,24}?連線到\s*IP\s*)設(?:定|影)機"""),
            "$1攝影機",
        )

        // UNV、AMD 本身是有效名稱，不能憑文字強制推測成 ONVIF。
        // 一串工程縮寫連續出現時，用頓號呈現，讓逐字稿更接近自然書寫。
        repeat(3) {
            text = text.replace(
                Regex("""(NVR|DVR|PoE|ONVIF|RTSP|VLAN|CCTV|RJ45|DHCP|DNS|VPN|LAN|WAN|UPS|IP|AP)\s+(?=(NVR|DVR|PoE|ONVIF|RTSP|VLAN|CCTV|RJ45|DHCP|DNS|VPN|LAN|WAN|UPS|IP|AP)(?![A-Za-z0-9]))"""),
                "$1、",
            )
        }

        return text
    }

    private fun replaceAsciiToken(
        input: String,
        tokenPattern: String,
        replacement: String,
    ): String =
        input.replace(
            Regex("(?i)(?<![A-Za-z0-9])(?:$tokenPattern)(?![A-Za-z0-9])"),
            replacement,
        )
}
