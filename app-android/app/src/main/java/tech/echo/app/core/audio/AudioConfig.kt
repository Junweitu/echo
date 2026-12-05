package tech.echo.app.core.audio

/**
 * 全天聆聽的音訊集中設定。
 *
 * 0.7.0 起不再每 32ms 執行 Silero 神經網路；待命階段只做極輕量 RMS 能量判斷。
 * 100ms 一幀可把 coroutine/配置/複製喚醒次數降到原來約三分之一，
 * 仍以預錄緩衝補回句首，兼顧省電與不漏字。
 */
object AudioConfig {
    /** ASR 與錄音統一使用 16kHz mono PCM16。 */
    const val SAMPLE_RATE = 16_000

    /** 100ms 一幀；全天待命時每秒只處理 10 幀。 */
    const val FRAME_SAMPLES = 1_600
    const val FRAME_MS = FRAME_SAMPLES * 1000 / SAMPLE_RATE

    // —— 超低功耗 VAD 狀態機 ——
    const val VAD_THRESHOLD = 0.5f
    /** 已開始錄音時採較低門檻，保護尾音及較輕的語音。 */
    const val VAD_CONTINUATION_THRESHOLD = 0.30f

    /** 舊測試/相容程式碼保留；0.7.0 正式路徑改由 AdaptiveEnergyVadDetector 自行估底噪。 */
    const val ENERGY_VAD_RMS_THRESHOLD = 0.006f

    /** 連續約 200ms 明顯人聲才啟動片段，避免碰撞聲誤觸發。 */
    const val SPEECH_START_FRAMES = 2

    /** 約 4 秒靜音才結束一段，優先保留自然停頓及後續語句。 */
    const val SILENCE_END_FRAMES = 40

    // —— 環形預錄緩衝 ——
    /** 觸發前保留 3 秒，補回較輕的句首。 */
    const val PREROLL_MS = 3_000
    const val PREROLL_FRAMES = PREROLL_MS / FRAME_MS

    // —— 片段邊界 ——
    /** 保留短促回應、數字與英文縮寫，由 ASR 判定是否有語音。 */
    const val MIN_SEGMENT_MS = 300

    /** 單段最多 60 秒，避免超長檔佔用記憶體。 */
    const val MAX_SEGMENT_MS = 60_000
}
