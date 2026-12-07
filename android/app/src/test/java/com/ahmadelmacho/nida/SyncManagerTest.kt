package com.ahmadelmacho.nida

import com.ahmadelmacho.nida.core.PendingGoogleOAuth
import com.ahmadelmacho.nida.core.SecretBox
import com.ahmadelmacho.nida.core.StoredSession
import com.ahmadelmacho.nida.core.SyncAccount
import com.ahmadelmacho.nida.core.SyncConnectionStatus
import com.ahmadelmacho.nida.core.SyncProtocol
import com.ahmadelmacho.nida.core.SyncStoreFile
import com.ahmadelmacho.nida.core.TrackerSyncItem
import kotlinx.serialization.encodeToString
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.CustomVoice
import com.ahmadelmacho.nida.model.MadhabId
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.model.ThemeMode
import com.ahmadelmacho.nida.model.TimeFormat
import com.ahmadelmacho.nida.model.TrackerEntry
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncManagerTest {
    @Test
    fun coldStartUiStateInitializesCleanlyAndExpiresStaleGoogleOAuth() {
        val fresh = SyncStoreFile()
        val ui = SyncProtocol.buildUiState(
            store = fresh,
            status = SyncConnectionStatus.SIGNED_OUT,
            error = null,
            serverUrl = "https://example.workers.dev",
            nowMs = 1_000_000L
        )
        assertFalse(ui.signedIn)
        assertNull(ui.error)
        assertFalse(ui.googleAuthPending)

        val staleOAuth = fresh.copy(
            pendingGoogleOAuth = PendingGoogleOAuth("s", "v", createdAtMs = 1_000L)
        )
        val uiAfterExpiry = SyncProtocol.buildUiState(
            store = staleOAuth,
            status = SyncConnectionStatus.SIGNED_OUT,
            error = null,
            serverUrl = "https://example.workers.dev",
            nowMs = 1_000L + SyncProtocol.OAUTH_PENDING_TTL_MS + 1L
        )
        assertFalse(uiAfterExpiry.googleAuthPending)
    }

    @Test
    fun pkceChallengeMatchesRfc7636Vector() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expected, SyncProtocol.pkceS256(verifier))
    }

    @Test
    fun sharedSectionDiffIgnoresDeviceLocalFields() {
        val base = AppSettings()
        val deviceOnly = base.copy(
            volume = 20,
            fadeInSeconds = 12,
            persistentNotification = false,
            notificationsOnly = true
        )
        assertTrue(SyncProtocol.diffSharedSections(base, deviceOnly).isEmpty())

        val sharedChanged = base.copy(
            madhab = MadhabId.HANAFI,
            timeFormat = TimeFormat.H24
        )
        assertEquals(
            setOf("calculation", "display"),
            SyncProtocol.diffSharedSections(base, sharedChanged).keys
        )
    }

    @Test
    fun applyingRemoteSectionsPreservesDeviceLocalAndCustomVoices() {
        val local = AppSettings(
            volume = 35,
            persistentNotification = false,
            customVoices = listOf(CustomVoice("custom_1", "Local", "regular", "/local/file.mp3"))
        )

        val displayPayload = buildJsonObject {
            put("theme", "light")
            put("timeFormat", "24h")
            put("showArabicNames", false)
        }
        val afterDisplay = SyncProtocol.applySection(local, "display", displayPayload)
        assertEquals(ThemeMode.LIGHT, afterDisplay.theme)
        assertEquals(TimeFormat.H24, afterDisplay.timeFormat)
        assertEquals(false, afterDisplay.showArabicNames)
        assertEquals(35, afterDisplay.volume)
        assertEquals(false, afterDisplay.persistentNotification)
        assertEquals(1, afterDisplay.customVoices.size)

        val voicesPayload = buildJsonObject {
            put("regularVoiceId", "custom_999")
            put("fajrVoiceId", "makkah_fajr")
            put("duaVoiceId", "dua_after_adhan")
            put("playDuaAfterDefault", false)
        }
        val afterVoices = SyncProtocol.applySection(afterDisplay, "voices", voicesPayload)
        assertEquals(local.regularVoiceId, afterVoices.regularVoiceId)
        assertEquals("makkah_fajr", afterVoices.fajrVoiceId)
        assertEquals(false, afterVoices.playDuaAfterDefault)
    }

    @Test
    fun initialUploadIncludesSignedOutMarksAndMissingPrefSections() {
        val localMarks = listOf(
            TrackerEntry("2026-12-06", PrayerId.FAJR, PrayerMark.ON_TIME),
            TrackerEntry("2026-12-07", PrayerId.DHUHR, PrayerMark.LATE)
        )
        val (trackerUp, prefsUp) = SyncProtocol.collectInitialUploadItems(
            localMarks = localMarks,
            localSettings = AppSettings(),
            cloudTrackerKeys = setOf("2026-12-06|fajr"),
            cloudPrefSections = setOf("display"),
            ts = 1_700_000_000_000L
        )
        assertEquals(1, trackerUp.size)
        assertEquals("2026-12-07", trackerUp[0].dateIso)
        assertEquals(PrayerId.DHUHR, trackerUp[0].prayerId)
        assertFalse("display" in prefsUp)
        assertEquals(4, prefsUp.size)
    }

    @Test
    fun accountSwitchClearsPreviousUsersOutboxAndCursor() {
        val prevStore = SyncStoreFile(
            accountUserId = "user-a",
            initialMergeDone = true,
            lastRev = 19L,
            pendingTracker = mapOf(
                "2026-12-07|fajr" to TrackerSyncItem("2026-12-07", PrayerId.FAJR, PrayerMark.ON_TIME, 100L)
            )
        )
        val switched = SyncProtocol.resetAccountStateForUser(prevStore, "user-b")
        assertEquals("user-b", switched.accountUserId)
        assertFalse(switched.initialMergeDone)
        assertEquals(0L, switched.lastRev)
        assertTrue(switched.pendingTracker.isEmpty())
    }

    @Test
    fun trackerSyncKeyMatchesCrossPlatformFormat() {
        assertEquals("2026-12-07|fajr", SyncProtocol.trackerSyncKey("2026-12-07", PrayerId.FAJR))
        assertEquals("2026-12-07|isha", SyncProtocol.trackerSyncKey("2026-12-07", PrayerId.ISHA))
    }

    @Test
    fun storePayloadCodecMigratesLegacyJsonAndHandlesEncryptedEnvelopes() {
        val original = SyncStoreFile(
            clientId = "client-123",
            session = StoredSession(
                user = SyncAccount(id = "u-1", email = "user@example.com", name = "Test", provider = "email"),
                accessToken = "access-abc",
                accessTokenExpiresAtMs = 1_800_000_000_000L,
                refreshToken = "refresh-xyz",
                sessionId = "sess-1",
                sessionExpiresAtMs = 1_900_000_000_000L
            ),
            accountUserId = "u-1"
        )
        val plainJson = SyncProtocol.json.encodeToString(original)

        val (legacyDecoded, needsMigration) = SyncProtocol.decodeStorePayload(plainJson) { null }
        assertTrue(needsMigration)
        assertEquals(original.session?.refreshToken, legacyDecoded.session?.refreshToken)
        assertEquals(original.clientId, legacyDecoded.clientId)

        val fakeEnvelope = "${SecretBox.ENVELOPE_PREFIX}AQIDBAUGBwgJCgsM:dGVzdGNpcGhlcg=="
        val encoded = SyncProtocol.encodeStorePayload(original) { fakeEnvelope }
        assertEquals(fakeEnvelope, encoded)

        val (encDecoded, encNeedsMigration) = SyncProtocol.decodeStorePayload(encoded) { plainJson }
        assertFalse(encNeedsMigration)
        assertEquals(original.session?.accessToken, encDecoded.session?.accessToken)

        val (corruptDecoded, corruptNeedsMigration) = SyncProtocol.decodeStorePayload(fakeEnvelope) { null }
        assertFalse(corruptNeedsMigration)
        assertNull(corruptDecoded.session)

        val fallback = SyncProtocol.encodeStorePayload(original) { throw IllegalStateException("no keystore") }
        assertEquals(plainJson, fallback)
    }
}
