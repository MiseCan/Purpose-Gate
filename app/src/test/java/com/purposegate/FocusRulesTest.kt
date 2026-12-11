package com.purposegate

import org.junit.Assert.*
import org.junit.Test

class FocusRulesTest {
    @Test fun decimalInputUsesTenthsOfASecond() {
        assertEquals(1.5, parseRuleSeconds("1.5", 60))
        assertEquals(null, parseRuleSeconds("1.55", 60))
        assertEquals(null, parseRuleSeconds("60.1", 60))

        assertEquals(300L, 0.3.toRuleMillis())
    }
}
