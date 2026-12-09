package dev.satotek.cellscope.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class BalancedColumnsTest {
    @Test
    fun avoidsALoneValueOnTheLastRow() {
        assertEquals(3, balancedColumns(count = 5, fits = 4))
        assertEquals(3, balancedColumns(count = 9, fits = 4))
    }

    @Test
    fun keepsTheWidestLayoutWhenItIsAlreadyEven() {
        assertEquals(4, balancedColumns(count = 4, fits = 4))
        assertEquals(4, balancedColumns(count = 8, fits = 4))
        assertEquals(4, balancedColumns(count = 3, fits = 4))
        assertEquals(4, balancedColumns(count = 7, fits = 4))
    }

    @Test
    fun narrowLayoutsAreLeftAlone() {
        assertEquals(2, balancedColumns(count = 5, fits = 2))
        assertEquals(1, balancedColumns(count = 5, fits = 1))
    }
}
