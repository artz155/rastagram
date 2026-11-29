package com.ayurust.app.ui

import com.ayurust.data.model.QrLoginCode
import com.ayurust.data.model.QrLoginStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline contract of the QR login timing and status mapping. No Android, no
 * native core and no network: the rules are the same ones the ViewModel runs.
 */
class QrLoginPolicyTest {

    private val expiresAt = 1_700_000_030L // Unix seconds
    private val expiresAtMillis = expiresAt * 1_000

    @Test
    fun refreshPointIsFiveSecondsBeforeExpiry() {
        assertEquals(expiresAt - 5, QrLoginPolicy.refreshAtSeconds(expiresAt))
    }

    @Test
    fun codeIsKeptOutsideTheRefreshWindow() {
        assertFalse(QrLoginPolicy.shouldRefresh(expiresAt, expiresAtMillis - 5_001))
        assertFalse(QrLoginPolicy.shouldRefresh(expiresAt, 0))
    }

    @Test
    fun codeRefreshesAtTheMargin() {
        // expires - 5s is the first moment the code must be re-exported.
        assertTrue(QrLoginPolicy.shouldRefresh(expiresAt, expiresAtMillis - 5_000))
        assertTrue(QrLoginPolicy.shouldRefresh(expiresAt, expiresAtMillis))
    }

    @Test
    fun refreshDelayCountsDown() {
        assertEquals(25_000, QrLoginPolicy.refreshDelayMillis(expiresAt, expiresAtMillis - 30_000))
        assertEquals(1_000, QrLoginPolicy.refreshDelayMillis(expiresAt, expiresAtMillis - 6_000))
    }

    @Test
    fun refreshDelayIsZeroOnceDue() {
        assertEquals(0, QrLoginPolicy.refreshDelayMillis(expiresAt, expiresAtMillis - 5_000))
        assertEquals(0, QrLoginPolicy.refreshDelayMillis(expiresAt, expiresAtMillis + 60_000))
    }

    @Test
    fun codeWithoutExpiryIsNeverRefreshedOnATimer() {
        assertFalse(QrLoginPolicy.shouldRefresh(0, System.currentTimeMillis()))
        assertEquals(0, QrLoginPolicy.refreshDelayMillis(0, System.currentTimeMillis()))
        assertEquals(0, QrLoginPolicy.refreshAtSeconds(0))
    }

    @Test
    fun migrateStatusCarriesTheDc() {
        assertEquals(QrLoginStatus.MIGRATE(2), QrLoginStatus.fromWire("migrate:2"))
        assertEquals(QrLoginStatus.MIGRATE(4), QrLoginStatus.fromWire(" migrate:4 "))
    }

    @Test
    fun malformedMigrateStatusIsUnknown() {
        assertEquals(QrLoginStatus.UNKNOWN("migrate:"), QrLoginStatus.fromWire("migrate:"))
        assertEquals(QrLoginStatus.UNKNOWN("migrate:0"), QrLoginStatus.fromWire("migrate:0"))
        assertEquals(QrLoginStatus.UNKNOWN("migrate:x"), QrLoginStatus.fromWire("migrate:x"))
    }

    @Test
    fun wireStatusesMapToOneOfTheFivePhases() {
        assertEquals(QrLoginStatus.WAITING, QrLoginStatus.fromWire("waiting"))
        assertEquals(QrLoginStatus.SUCCESS, QrLoginStatus.fromWire("success"))
        assertEquals(QrLoginStatus.PASSWORD, QrLoginStatus.fromWire("password"))
        assertEquals(QrLoginStatus.EXPIRED, QrLoginStatus.fromWire("expired"))
    }

    @Test
    fun unknownWireValuesStayUnknownInsteadOfFailing() {
        assertEquals(QrLoginStatus.UNKNOWN("accepted"), QrLoginStatus.fromWire("accepted"))
        assertEquals(QrLoginStatus.UNKNOWN(""), QrLoginStatus.fromWire(""))
    }

    @Test
    fun onlySuccessIsTerminal() {
        assertTrue(QrLoginPolicy.isTerminal(QrLoginStatus.SUCCESS))
        assertFalse(QrLoginPolicy.isTerminal(QrLoginStatus.WAITING))
        assertFalse(QrLoginPolicy.isTerminal(QrLoginStatus.PASSWORD))
        assertFalse(QrLoginPolicy.isTerminal(QrLoginStatus.MIGRATE(2)))
        assertFalse(QrLoginPolicy.isTerminal(QrLoginStatus.EXPIRED))
    }

    @Test
    fun migrateAndExpiredRestartTheCode() {
        assertTrue(QrLoginPolicy.needsRestart(QrLoginStatus.MIGRATE(2)))
        assertTrue(QrLoginPolicy.needsRestart(QrLoginStatus.EXPIRED))
        assertFalse(QrLoginPolicy.needsRestart(QrLoginStatus.WAITING))
        assertFalse(QrLoginPolicy.needsRestart(QrLoginStatus.PASSWORD))
    }

    @Test
    fun waitingAndUnknownKeepPolling() {
        assertTrue(QrLoginPolicy.isTransient(QrLoginStatus.WAITING))
        assertTrue(QrLoginPolicy.isTransient(QrLoginStatus.UNKNOWN("?")))
        assertFalse(QrLoginPolicy.isTransient(QrLoginStatus.SUCCESS))
        assertFalse(QrLoginPolicy.isTransient(QrLoginStatus.EXPIRED))
    }

    @Test
    fun canDrawRequiresBothTokenAndUrl() {
        val code = QrLoginCode(token = byteArrayOf(1, 2), url = "tg://login?token=AQI", expiresAt = 1L)
        assertTrue(QrLoginPolicy.canDraw(code, QrLoginStatus.WAITING))
        assertFalse(QrLoginPolicy.canDraw(null, QrLoginStatus.WAITING))
        assertFalse(QrLoginPolicy.canDraw(code.copy(token = ByteArray(0)), QrLoginStatus.WAITING))
        assertFalse(QrLoginPolicy.canDraw(code.copy(url = ""), QrLoginStatus.WAITING))
    }

    @Test
    fun theCodeIsHiddenWhileMigrating() {
        val code = QrLoginCode(token = byteArrayOf(1), url = "tg://login?token=AQ", expiresAt = 1L)
        assertFalse(QrLoginPolicy.canDraw(code, QrLoginStatus.MIGRATE(2)))
    }

    @Test
    fun pollingHappensEveryTwoSeconds() {
        assertEquals(2_000L, QrLoginPolicy.POLL_INTERVAL_MS)
    }
}
