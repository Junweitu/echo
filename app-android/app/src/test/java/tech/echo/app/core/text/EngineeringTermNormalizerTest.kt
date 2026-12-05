package tech.echo.app.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineeringTermNormalizerTest {

    @Test
    fun normalizesTermsAdjacentToChinese() {
        assertEquals(
            "順便確認NVR、DVR、PoE交換器跟門禁系統",
            EngineeringTermNormalizer.normalize("順便確認nvr dvrpl交換器跟門禁系統"),
        )
    }

    @Test
    fun normalizesK100RealWorldDvrpleTranscript() {
        val source = "今天早上我先處理公司的監視器問題，下午準備去客戶那邊檢查網路設備，順便確認NVR dvrple交換器跟門禁系統明天再打電話確認報價。"
        val expected = "今天早上我先處理公司的監視器問題，下午準備去客戶那邊檢查網路設備，順便確認NVR、DVR、PoE交換器跟門禁系統明天再打電話確認報價。"
        assertEquals(expected, EngineeringTermNormalizer.normalize(source))
        assertEquals(expected, EngineeringTermNormalizer.normalize(expected))
    }

    @Test
    fun normalizesContextBoundDvrPoeVariants() {
        for (variant in listOf("dvrpl", "dvrple", "DVR P L E", "dvrp1e", "dvrpie", "dvrpoe")) {
            assertEquals("DVR、PoE交換器", EngineeringTermNormalizer.normalize(variant + "交換器"))
            assertEquals("DVR、PoE交換機", EngineeringTermNormalizer.normalize(variant + "交換機"))
        }
    }

    @Test
    fun doesNotGuessAmbiguousDvrpleOutsideSwitchContext() {
        for (source in listOf("dvrple", "dvrple型號", "xdvrple交換器", "dvrplex交換器")) {
            assertEquals(source, EngineeringTermNormalizer.normalize(source))
        }
    }

    @Test
    fun normalizesSeparatedBasicModelOutput() {
        assertEquals(
            "DVR、NVR、PoE",
            EngineeringTermNormalizer.normalize("Dvr mvr p o e"),
        )
    }

    @Test
    fun normalizesCommonNetworkTerms() {
        assertEquals(
            "檢查ONVIF、RTSP、VLAN、RJ45、DHCP、DNS",
            EngineeringTermNormalizer.normalize("檢查onvif rtsp vlan r j 4 5 dhcp dns"),
        )
    }

    @Test
    fun leavesOrdinaryChineseUntouched() {
        val source = "今天下午去客戶那邊檢查網路設備，明天記得確認報價。"
        assertEquals(source, EngineeringTermNormalizer.normalize(source))
    }

    @Test
    fun correctsK100ContextBoundNetworkTerms() {
        assertEquals(
            "客戶的NVR無法連線到IP攝影機。確認DHCP、DNS和VLAN的設定是否正確？",
            EngineeringTermNormalizer.normalize("客戶的NVR無法連線到IP設定機。確認DHCP Dms和VLAN的設定是否正確？"),
        )
        assertEquals(
            "客戶的NVR無法連線到IP攝影機，確認DHCP、DNS和VLAN的設定是否正確？",
            EngineeringTermNormalizer.normalize("客戶的NVR無法連線到IP設影機，確認DHCP Dms和vn的設定是否正確？"),
        )
    }

    @Test
    fun preservesAmbiguousNamesAndLegitimateContext() {
        for (source in listOf(
            "測試AMD處理器和UNV攝影機",
            "測試UNV和RTSP的連線功能",
            "測試amd和RTSP的連線功能",
            "確認DMS和VN的設定",
            "確認DHCP和DMS管理系統",
            "確認IP設定機",
            "我們是乙級電信工程業",
        )) {
            assertEquals(source, EngineeringTermNormalizer.normalize(source))
        }
    }

    @Test
    fun contextCorrectionsAreIdempotent() {
        val once = EngineeringTermNormalizer.normalize("NVR無法連線到IP設影機，確認DHCP Dms和vn的設定")
        assertEquals(once, EngineeringTermNormalizer.normalize(once))
    }

    @Test
    fun correctsObservedPoeAndDnsButNeverInventsMissingVlan() {
        val source = "檢查po一交換器和RJ45網路接頭確認DHCP dna的設定是否正確，在測試unv和RTSP的連線功能"
        val expected = "檢查PoE交換器和RJ45網路接頭確認DHCP、DNS的設定是否正確，在測試unv和RTSP的連線功能"
        assertEquals(expected, EngineeringTermNormalizer.normalize(source))
        assertEquals(expected, EngineeringTermNormalizer.normalize(expected))
    }

    @Test
    fun preservesUnrelatedDnaAndPoText() {
        for (source in listOf(
            "DNA檢測報告",
            "確認DHCP和DNA資料庫",
            "確認DHCP DNA的分析結果",
            "po一張照片",
            "xpo一交換器",
            "UNV和RTSP的連線功能",
        )) {
            assertEquals(source, EngineeringTermNormalizer.normalize(source))
        }
    }
}
