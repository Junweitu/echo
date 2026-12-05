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
}
