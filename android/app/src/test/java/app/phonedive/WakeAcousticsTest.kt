package app.phonedive
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
class WakeAcousticsTest {
    private fun template(n:Int, reverse:Boolean=false) = Array(n){i->FloatArray(WakeAcoustics.DIM){j->sin((if(reverse)n-i else i)*.29+j*.48).toFloat()}}
    @Test fun samePhraseDistanceIsSmall(){val a=template(40);assertEquals(0.0,WakeAcoustics.distance(a,a),1e-6)}
    @Test fun refusesShortIncidentalSound(){assertTrue(WakeAcoustics.distance(template(12),template(40)).isInfinite())}
    @Test fun needsTwoTemplates(){val a=template(40);val c=template(12);assertTrue(WakeAcoustics.matches(a,listOf(a,a,c),.22));assertFalse(WakeAcoustics.matches(a,listOf(a,c,c),.22))}
    @Test fun rejectsSilence(){assertNull(WakeAcoustics.features(ShortArray(16000)))}
    @Test fun validatesEnrollment(){val a=template(40);assertNotNull(WakeAcoustics.calibration(listOf(a,a,a)));assertNull(WakeAcoustics.calibration(listOf(a,a,template(12))))}
}
