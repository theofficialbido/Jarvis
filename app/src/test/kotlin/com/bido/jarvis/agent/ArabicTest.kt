package com.bido.jarvis.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArabicTest {
    @Test fun arabicYes() {
        listOf("نعم", "ايوه", "أيوة", "إيه", "اكيد", "أكيد.", "تمام", "ماشي", "اوكي", "يلا", "ابشر", "ارسلها", "ايوه ارسلها", "تمام يلا", "نعم، من فضلك", "ابعتها")
            .forEach { assertEquals(it, YesNo.Answer.YES, YesNo.classify(it)) }
    }

    @Test fun arabicNo() {
        listOf("لا", "لأ", "لا.", "الغي", "إلغاء", "بلاش", "لا خلاص", "انسى", "لا تبعتها", "لا ترسل", "لا شكرا")
            .forEach { assertEquals(it, YesNo.Answer.NO, YesNo.classify(it)) }
    }

    @Test fun arabicOtherGoesToTheModel() {
        listOf("ايه؟", "لا، قوله الساعة ستة", "ايوه بس غير الوقت", "شو عندي اليوم", "ارسلها لأحمد بدل")
            .forEach { assertEquals(it, YesNo.Answer.OTHER, YesNo.classify(it)) }
    }

    @Test fun englishStillWorks() {
        assertEquals(YesNo.Answer.YES, YesNo.classify("yes please"))
        assertEquals(YesNo.Answer.NO, YesNo.classify("cancel"))
    }

    @Test fun detection() {
        assertTrue(Lang.isArabic("ذكرني بكرة الساعة ٨"))
        assertTrue(Lang.isArabic("ok تمام"))
        assertFalse(Lang.isArabic("remind me to call محمد tomorrow at eight"))
        assertFalse(Lang.isArabic("123"))
    }

    @Test fun normalization() {
        assertEquals("ايوه", Lang.normalizeArabic("أيوَة"))
        assertEquals("الغاء", Lang.normalizeArabic("إلغاء"))
        assertEquals("انسي", Lang.normalizeArabic("انسى"))
    }
}
