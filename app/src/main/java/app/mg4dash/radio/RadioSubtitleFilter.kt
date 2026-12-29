package app.mg4dash.radio

/**
 * Pure, testable filter guarding RadioEngine subtitle updates against stale RDS RT / DAB DLS echoes
 * after a band switch or frequency tune.
 */
object RadioSubtitleFilter {
    fun isEchoOfPreviousDabText(candidateRt: String, lastDabDls: String): Boolean {
        val rt = candidateRt.trim()
        val dab = lastDabDls.trim()
        return rt.isNotEmpty() && dab.isNotEmpty() && rt.equals(dab, ignoreCase = true)
    }

    fun shouldAcceptAnalogRt(
        candidateRt: String,
        lastDabDls: String,
        elapsedSinceSwitchMs: Long,
        echoWindowMs: Long = 15_000L,
    ): Boolean {
        if (elapsedSinceSwitchMs < echoWindowMs && isEchoOfPreviousDabText(candidateRt, lastDabDls)) {
            return false
        }
        return true
    }
}
