package io.github.simonmcschubert.workout.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KnownTest {
    private val devices = KnownDevices()
        .with(Kind.STRAP, "A", "Chest").with(Kind.PM5, "P", "PM5 430000000").with(Kind.STRAP, "B", "Wrist")

    private val KnownDevices.names get() = all.map { it.title }

    private fun KnownDevices.strap(address: String) = find(Kind.STRAP, address, null)!!

    @Test
    fun `the order stays when devices connect, change and become favorite`() {
        val later = devices.used(Kind.STRAP, "B", 5).with(Kind.STRAP, "A", "Chest").favor(devices.strap("B"), true).rename(devices.strap("A"), "Mine")
        assertEquals(listOf("Mine", "PM5 430000000", "Wrist"), later.names)
    }

    @Test
    fun `the favorite connects first, then the one used last`() {
        val used = devices.used(Kind.STRAP, "A", 1).used(Kind.STRAP, "B", 2)
        assertEquals("Wrist", KnownDevices.first(used.of(Kind.STRAP))?.title)
        assertEquals("Chest", KnownDevices.first(used.favor(used.strap("A"), true).of(Kind.STRAP))?.title)
        assertNull(KnownDevices.first(emptyList()))
    }

    @Test
    fun `the favorite takes over, but not in a workout or from a device chosen by hand`() {
        assertNull(devices.successor(Kind.STRAP, "B", byHand = false, busy = false))
        val favored = devices.favor(devices.strap("A"), true)
        assertEquals("Chest", favored.successor(Kind.STRAP, "B", byHand = false, busy = false)?.title)
        assertNull(favored.successor(Kind.STRAP, "B", byHand = true, busy = false))
        assertNull(favored.successor(Kind.STRAP, "B", byHand = false, busy = true))
        assertNull(favored.successor(Kind.STRAP, "A", byHand = false, busy = false))
        assertNull(favored.successor(Kind.PM5, "P", byHand = false, busy = false))
    }

    @Test
    fun `each kind has its own favorite, and only one`() {
        val pm5 = devices.of(Kind.PM5).single()
        val favored = devices.favor(pm5, true).favor(devices.strap("A"), true).favor(devices.strap("B"), true)
        assertEquals(listOf("PM5 430000000", "Wrist"), favored.all.filter { it.favorite }.map { it.title })
        assertEquals(listOf("PM5 430000000"), favored.favor(devices.strap("B"), false).all.filter { it.favorite }.map { it.title })
    }

    @Test
    fun `a new name survives a connection, and an empty one brings back the device's own`() {
        val renamed = devices.rename(devices.strap("A"), " Mine ")
        assertEquals("Mine", renamed.with(Kind.STRAP, "A", "Chest 2").strap("A").title)
        assertEquals("Chest 2", renamed.with(Kind.STRAP, "A", "Chest 2").rename(devices.strap("A"), " ").strap("A").title)
        assertEquals("", devices.rename(devices.strap("A"), "Chest").strap("A").label)
    }

    @Test
    fun `a PM5 with a new address is the same, a strap is not`() {
        val moved = devices.rename(devices.of(Kind.PM5).single(), "Gym").with(Kind.PM5, "Q", "PM5 430000000")
        assertEquals("Gym" to "Q", moved.of(Kind.PM5).single().let { it.title to it.address })
        assertEquals(3, devices.with(Kind.STRAP, "C", "Chest").of(Kind.STRAP).size)
    }

    @Test
    fun `a device without a name keeps the one it had`() {
        assertEquals("Chest", devices.with(Kind.STRAP, "A", null).strap("A").title)
        assertEquals("D", devices.with(Kind.STRAP, "D", null).strap("D").title)
    }

    @Test
    fun `only the forgotten device goes`() {
        assertEquals(listOf("PM5 430000000", "Wrist"), devices.without(devices.strap("A")).names)
    }
}
