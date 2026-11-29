package com.ayurust.app.account

/**
 * One Telegram account slot. Every slot owns a separate MTProto session file,
 * session encryption key and local SQLite database, so two accounts never share
 * authorization keys or cached messages.
 *
 * Slot 0 is the legacy install: it keeps the historical paths
 * (`filesDir/telegram.session`, `databases/ayurust.db`) so upgrading an existing
 * user does not move or re-encrypt anything.
 */
data class AccountSlot(
    val id: Int,
    val userId: Long? = null,
    val name: String? = null,
    val username: String? = null,
    val phone: String? = null,
    val authorized: Boolean = false,
)

/** Registry snapshot: registered slots in ascending id order and the active one. */
data class AccountRegistryState(
    val activeSlot: Int = 0,
    val slots: List<AccountSlot> = listOf(AccountSlot(0)),
)

/**
 * Pure slot bookkeeping. Android persistence lives in [AccountSlots]; this
 * object is deliberately free of `Context` so the rules can be unit-tested on
 * the JVM.
 */
object AccountRegistry {
    const val MAX_SLOTS = 5

    /** Valid slot ids, in preference order for "next free slot". */
    val SLOT_IDS: IntRange = 0 until MAX_SLOTS

    /**
     * Normalizes a stored or missing snapshot. An empty registry is a legacy
     * install, so it becomes slot 0; invalid ids and duplicate slots are
     * dropped, and an unknown active slot falls back to the lowest registered
     * one.
     */
    fun migrate(stored: AccountRegistryState?): AccountRegistryState {
        if (stored == null) return AccountRegistryState()
        val slots = stored.slots
            .filter { slot -> slot.id in SLOT_IDS }
            .distinctBy { slot -> slot.id }
            .sortedBy { slot -> slot.id }
        if (slots.isEmpty()) return AccountRegistryState()
        val active = stored.activeSlot
            .takeIf { id -> slots.any { slot -> slot.id == id } }
            ?: slots.first().id
        return AccountRegistryState(activeSlot = active, slots = slots)
    }

    /** Lowest unused slot id, or null when all five slots are taken. */
    fun nextFreeSlot(state: AccountRegistryState): Int? {
        val current = migrate(state)
        return SLOT_IDS.firstOrNull { id -> current.slots.none { slot -> slot.id == id } }
    }

    /**
     * Occupies the next free slot, makes it active and returns the new state.
     * Null when the five-slot limit is reached.
     */
    fun addAccount(state: AccountRegistryState): AccountRegistryState? {
        val current = migrate(state)
        val free = nextFreeSlot(current) ?: return null
        val slots = (current.slots + AccountSlot(free)).sortedBy { slot -> slot.id }
        return current.copy(activeSlot = free, slots = slots)
    }

    /** Makes an existing slot active. Null when the slot is not registered. */
    fun switchTo(state: AccountRegistryState, slot: Int): AccountRegistryState? {
        val current = migrate(state)
        if (current.slots.none { it.id == slot }) return null
        return current.copy(activeSlot = slot)
    }

    /**
     * Removes a non-active slot. The active slot cannot be removed: switching
     * away first keeps exactly one bridge/session alive at rest. Null when the
     * request is rejected.
     */
    fun removeAccount(state: AccountRegistryState, slot: Int): AccountRegistryState? {
        val current = migrate(state)
        if (slot == current.activeSlot) return null
        if (current.slots.none { it.id == slot }) return null
        return current.copy(slots = current.slots.filterNot { it.id == slot })
    }

    /**
     * Marks a slot signed in and fills the fields Telegram exposed. Missing
     * values keep whatever was stored before, so a failed profile call does not
     * erase the name shown in the drawer.
     */
    fun recordAuthorized(
        state: AccountRegistryState,
        slot: Int,
        userId: Long? = null,
        name: String? = null,
        username: String? = null,
        phone: String? = null,
    ): AccountRegistryState {
        val current = migrate(state)
        return current.update(slot) { stored ->
            stored.copy(
                userId = userId ?: stored.userId,
                name = clean(name) ?: stored.name,
                username = clean(username) ?: stored.username,
                phone = clean(phone) ?: stored.phone,
                authorized = true,
            )
        }
    }

    /** Logout keeps the slot and its profile fields but clears the flag. */
    fun setAuthorized(
        state: AccountRegistryState,
        slot: Int,
        authorized: Boolean,
    ): AccountRegistryState {
        val current = migrate(state)
        return current.update(slot) { it.copy(authorized = authorized) }
    }

    private fun AccountRegistryState.update(
        slot: Int,
        transform: (AccountSlot) -> AccountSlot,
    ): AccountRegistryState = copy(
        slots = slots.map { stored ->
            if (stored.id == slot) transform(stored) else stored
        },
    )

    private fun clean(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }
}
