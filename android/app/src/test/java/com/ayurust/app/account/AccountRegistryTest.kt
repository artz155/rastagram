package com.ayurust.app.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Slot bookkeeping rules; no Android and no native core. */
class AccountRegistryTest {

    @Test
    fun missingRegistryBecomesTheLegacySlotZero() {
        val state = AccountRegistry.migrate(null)

        assertEquals(0, state.activeSlot)
        assertEquals(1, state.slots.size)
        assertEquals(0, state.slots.single().id)
        assertFalse(state.slots.single().authorized)
    }

    @Test
    fun migrationDropsInvalidAndDuplicateSlotsAndRepairsActiveId() {
        val state = AccountRegistry.migrate(
            AccountRegistryState(
                activeSlot = 9,
                slots = listOf(
                    AccountSlot(id = 3, name = "Third"),
                    AccountSlot(id = 3, name = "Duplicate"),
                    AccountSlot(id = 7, name = "Out of range"),
                    AccountSlot(id = 1, name = "Second"),
                ),
            ),
        )

        assertEquals(listOf(1, 3), state.slots.map { it.id })
        // Unknown active id falls back to the lowest registered slot.
        assertEquals(1, state.activeSlot)
    }

    @Test
    fun addOccupiesTheLowestFreeSlotAndActivatesIt() {
        val state = AccountRegistry.migrate(null).let { initial ->
            AccountRegistry.addAccount(initial)
        }

        assertNotNull(state)
        assertEquals(1, state!!.activeSlot)
        assertEquals(listOf(0, 1), state.slots.map { it.id })
    }

    @Test
    fun addFillsAGapInsteadOfAppending() {
        val stored = AccountRegistryState(
            activeSlot = 0,
            slots = listOf(AccountSlot(0), AccountSlot(2), AccountSlot(4)),
        )

        val next = AccountRegistry.addAccount(stored)

        assertEquals(1, next?.activeSlot)
        assertEquals(listOf(0, 1, 2, 4), next?.slots?.map { it.id })
    }

    @Test
    fun nextFreeSlotSkipsRegisteredIds() {
        val state = AccountRegistryState(
            activeSlot = 0,
            slots = listOf(AccountSlot(0), AccountSlot(1), AccountSlot(3)),
        )

        assertEquals(2, AccountRegistry.nextFreeSlot(state))
        assertEquals(
            4,
            AccountRegistry.nextFreeSlot(
                AccountRegistryState(
                    activeSlot = 0,
                    slots = listOf(AccountSlot(0), AccountSlot(1), AccountSlot(2), AccountSlot(3)),
                ),
            ),
        )
        assertNull(
            AccountRegistry.nextFreeSlot(
                AccountRegistryState(
                    activeSlot = 0,
                    slots = AccountRegistry.SLOT_IDS.map { AccountSlot(it) },
                ),
            ),
        )
    }

    @Test
    fun addStopsAtFiveSlots() {
        val full = AccountRegistryState(
            activeSlot = 0,
            slots = AccountRegistry.SLOT_IDS.map { AccountSlot(it) },
        )

        assertNull(AccountRegistry.addAccount(full))
    }

    @Test
    fun switchRequiresARegisteredSlot() {
        val state = AccountRegistryState(
            activeSlot = 0,
            slots = listOf(AccountSlot(0), AccountSlot(1)),
        )

        assertEquals(1, AccountRegistry.switchTo(state, 1)?.activeSlot)
        assertNull(AccountRegistry.switchTo(state, 3))
        assertNull(AccountRegistry.switchTo(state, 9))
    }

    @Test
    fun activeSlotCannotBeRemoved() {
        val state = AccountRegistryState(
            activeSlot = 1,
            slots = listOf(AccountSlot(0), AccountSlot(1)),
        )

        assertNull(AccountRegistry.removeAccount(state, 1))
        // Slot 0 is not active, so it may go; nothing re-adds it as legacy.
        val removed = AccountRegistry.removeAccount(state, 0)
        assertEquals(listOf(1), removed?.slots?.map { it.id })
        assertEquals(1, removed?.activeSlot)
    }

    @Test
    fun removingAnUnknownSlotIsRejected() {
        assertNull(
            AccountRegistry.removeAccount(
                AccountRegistryState(activeSlot = 0, slots = listOf(AccountSlot(0))),
                2,
            ),
        )
    }

    @Test
    fun recordAuthorizedFillsFieldsAndTrimsBlanks() {
        val state = AccountRegistry.recordAuthorized(
            state = AccountRegistryState(),
            slot = 0,
            userId = 42L,
            name = "  Alice  ",
            username = " ali ",
            phone = "+15551234567",
        )

        val slot = state.slots.single()
        assertTrue(slot.authorized)
        assertEquals(42L, slot.userId)
        assertEquals("Alice", slot.name)
        assertEquals("ali", slot.username)
        assertEquals("+15551234567", slot.phone)
    }

    @Test
    fun recordAuthorizedKeepsPreviousValuesWhenTelegramOmitsThem() {
        val seeded = AccountRegistry.recordAuthorized(
            state = AccountRegistryState(),
            slot = 0,
            name = "Alice",
            username = "ali",
        )

        val state = AccountRegistry.recordAuthorized(
            state = seeded,
            slot = 0,
            userId = 7L,
            name = "   ",
            username = null,
            phone = "",
        )

        val slot = state.slots.single()
        assertEquals("Alice", slot.name)
        assertEquals("ali", slot.username)
        assertEquals(7L, slot.userId)
        assertTrue(slot.authorized)
    }

    @Test
    fun logoutClearsOnlyTheAuthorizedFlag() {
        val signedIn = AccountRegistry.recordAuthorized(
            state = AccountRegistryState(),
            slot = 0,
            name = "Alice",
            phone = "+15551234567",
        )

        val signedOut = AccountRegistry.setAuthorized(signedIn, 0, false)

        val slot = signedOut.slots.single()
        assertFalse(slot.authorized)
        assertEquals("Alice", slot.name)
        assertEquals("+15551234567", slot.phone)
        assertEquals(0, signedOut.activeSlot)
    }
}
