package dev.satotek.cellscope

import dev.satotek.cellscope.monitor.ResumeAction
import dev.satotek.cellscope.monitor.ResumePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class BootResumePolicyTest {
    @Test fun nothingToResumeWhenMonitoringAndOverlayAreOff() {
        assertEquals(ResumeAction.NONE, ResumePolicy.action(overlayActive = false, monitoring = false, backgroundLocation = false))
        assertEquals(ResumeAction.NONE, ResumePolicy.action(overlayActive = false, monitoring = false, backgroundLocation = true))
    }

    @Test fun monitoringRestartsDirectlyWithBackgroundLocation() {
        assertEquals(ResumeAction.START, ResumePolicy.action(overlayActive = false, monitoring = true, backgroundLocation = true))
    }

    @Test fun monitoringWithoutBackgroundLocationAsksForATap() {
        assertEquals(ResumeAction.NOTIFY, ResumePolicy.action(overlayActive = false, monitoring = true, backgroundLocation = false))
    }

    @Test fun anOverlayCanAlwaysRestartAsSpecialUse() {
        assertEquals(ResumeAction.START, ResumePolicy.action(overlayActive = true, monitoring = false, backgroundLocation = false))
        assertEquals(ResumeAction.START, ResumePolicy.action(overlayActive = true, monitoring = true, backgroundLocation = false))
    }
}
