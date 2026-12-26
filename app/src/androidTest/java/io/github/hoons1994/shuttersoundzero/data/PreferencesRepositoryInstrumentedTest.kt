package io.github.hoons1994.shuttersoundzero.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import io.github.hoons1994.shuttersoundzero.data.model.AppThemeMode

@RunWith(AndroidJUnit4::class)
class PreferencesRepositoryInstrumentedTest {
    @Test fun donationInvitationRequiresVerifiedMuteAndIsClaimedOnlyOnceAcrossRecreation() {
        val repository = PreferencesRepository(context)
        assertFalse(repository.claimDonationPrompt())
        repository.recordCameraMuteSuccess(false)
        assertFalse(repository.claimDonationPrompt())
        repository.recordCameraMuteSuccess(true)
        assertTrue(PreferencesRepository(context).claimDonationPrompt())
        repository.recordCameraMuteSuccess(true)
        repository.recordCameraMuteSuccess(false)
        repository.recordCameraMuteSuccess(true)
        assertFalse(PreferencesRepository(context).claimDonationPrompt())
    }

    @Test fun restoringBeforeInvitationIsShownClearsOnlyThePendingInvitation() {
        val repository = PreferencesRepository(context)
        repository.shouldMuteOnBoot = true
        repository.lastConnectPort = 43210
        repository.lastSetupIssue = SetupIssue.CAMERA_APPLY
        repository.recordCameraMuteSuccess(true)
        repository.recordCameraMuteSuccess(false)
        val reloaded = PreferencesRepository(context)
        assertFalse(reloaded.claimDonationPrompt())
        assertTrue(reloaded.shouldMuteOnBoot)
        assertEquals(43210, reloaded.lastConnectPort)
        assertEquals(SetupIssue.CAMERA_APPLY, reloaded.lastSetupIssue)
        reloaded.recordCameraMuteSuccess(true)
        assertTrue(reloaded.claimDonationPrompt())
    }

    @Test fun simultaneousRepositoryClaimsCannotRepeatTheInvitation() {
        PreferencesRepository(context).recordCameraMuteSuccess(true)
        val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val claims = (1..2).map {
                executor.submit<Boolean> { PreferencesRepository(context).claimDonationPrompt() }
            }.map { it.get(5, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1, claims.count { it })
        } finally { executor.shutdownNow() }
    }

    @Test fun pendingRestoreTargetSurvivesRepositoryRecreationAndCanBeCleared() {
        val repository = PreferencesRepository(context)
        assertEquals(null, repository.pendingPairingTarget)
        repository.pendingPairingTarget = false
        assertEquals(false, PreferencesRepository(context).pendingPairingTarget)
        repository.pendingPairingTarget = null
        assertEquals(null, PreferencesRepository(context).pendingPairingTarget)
    }

    @Test fun legacyApplyFailureKeepsAuthenticationUntilTheRequestIsInvalidated() {
        assertTrue(context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("pending_pairing_target", false)
            .putString("last_setup_issue", SetupIssue.CAMERA_APPLY.name)
            .commit())
        val repository = PreferencesRepository(context)
        val legacy = requireNotNull(repository.pendingPairingSetup())
        assertTrue(legacy.authenticated)
        repository.lastSetupIssue = SetupIssue.LOCAL_NETWORK_PERMISSION
        assertTrue(requireNotNull(PreferencesRepository(context).pendingPairingSetup()).authenticated)
        repository.lastSetupIssue = null
        assertTrue(requireNotNull(PreferencesRepository(context).pendingPairingSetup()).authenticated)

        repository.invalidatePairingAuthentication()
        val invalidated = requireNotNull(repository.pendingPairingSetup())
        assertFalse(invalidated.authenticated)
        assertFalse(invalidated.targetMuted)
        org.junit.Assert.assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            repository.recordPairingAuthenticated(legacy.revision)
        }
        assertFalse(requireNotNull(repository.pendingPairingSetup()).authenticated)
    }

    private lateinit var context: Context
    private var prepared = false

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prepared = true
        clearPreferences()
    }

    @After
    fun tearDown() {
        if (!prepared) return
        clearPreferences()
    }

    @Test
    fun themeMode_defaultsToSystemAndPersistsEveryChoice() {
        assertEquals(AppThemeMode.SYSTEM, PreferencesRepository(context).appThemeMode)
        AppThemeMode.entries.forEach { mode ->
            PreferencesRepository(context).appThemeMode = mode
            assertEquals(mode, PreferencesRepository(context).appThemeMode)
        }
    }

    @Test
    fun changingTheme_preservesCameraAndSetupFailurePreferences() {
        val repository = PreferencesRepository(context)
        repository.shouldMuteOnBoot = true
        repository.lastConnectPort = 43210
        repository.lastSetupIssue = SetupIssue.CAMERA_APPLY
        AppThemeMode.entries.forEach { repository.appThemeMode = it }

        val reloaded = PreferencesRepository(context)
        assertTrue(reloaded.shouldMuteOnBoot)
        assertTrue(reloaded.hasAdbLinkageHistory)
        assertEquals(43210, reloaded.lastConnectPort)
        assertEquals(SetupIssue.CAMERA_APPLY, reloaded.lastSetupIssue)
    }

    @Test
    fun unknownThemeMode_fallsBackToSystem() {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString("app_theme_mode", "unknown").commit()
        assertEquals(AppThemeMode.SYSTEM, PreferencesRepository(context).appThemeMode)
    }

    @Test
    fun themeListener_observesOtherRepositoryAndCanBeRemoved() {
        val repository = PreferencesRepository(context)
        val observed = mutableListOf<AppThemeMode>()
        lateinit var listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            listener = repository.registerThemeChangeListener { observed += it }
            PreferencesRepository(context).appThemeMode = AppThemeMode.DARK
            repository.unregisterThemeChangeListener(listener)
            PreferencesRepository(context).appThemeMode = AppThemeMode.LIGHT
        }
        assertEquals(listOf(AppThemeMode.DARK), observed)
    }

    @Test
    fun permissionRevokedFlag_persistsAcrossRepositoryInstances() {
        PreferencesRepository(context).isPermissionRevokedByUser = true

        assertTrue(PreferencesRepository(context).isPermissionRevokedByUser)
    }

    @Test fun pairingModeSurvivesReloadAndChangesOnlyOnNextSetup() {
        val repository = PreferencesRepository(context)
        val first = repository.beginPairingSetup(true)
        assertFalse(first.reconnecting)
        // Retrying preparation without a previous pairing must still be first setup.
        val retry = repository.beginPairingSetup(true, resetIdentity = true)
        assertFalse(retry.reconnecting)
        repository.lastConnectPort = 37123
        assertFalse(requireNotNull(PreferencesRepository(context).pendingPairingSetup()).reconnecting)
        repository.finishPairingSetup(retry.revision)
        assertTrue(repository.beginPairingSetup(true).reconnecting)
    }

    @Test
    fun initialNoticeMigration_distinguishesFreshAndExistingInstall() {
        val freshRepository = PreferencesRepository(context)
        freshRepository.ensureInitialNoticeMigration()
        assertFalse(freshRepository.hasSeenInitialNotice)

        clearPreferences()
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("should_mute_on_boot", true)
            .commit()

        val existingRepository = PreferencesRepository(context)
        existingRepository.ensureInitialNoticeMigration()
        assertTrue(existingRepository.hasSeenInitialNotice)
    }

    @Test
    fun clearingTransientAdbState_removesPortButPreservesUserSettingsAndLinkageHistory() {
        val repository = PreferencesRepository(context)
        repository.shouldMuteOnBoot = true
        repository.isAppLockEnabled = true
        repository.lastConnectPort = 43210

        assertTrue(repository.hasAdbLinkageHistory)

        repository.clearTransientAdbConnectionState()

        val reloaded = PreferencesRepository(context)
        assertEquals(-1, reloaded.lastConnectPort)
        assertTrue(reloaded.hasAdbLinkageHistory)
        assertTrue(reloaded.shouldMuteOnBoot)
        assertTrue(reloaded.isAppLockEnabled)
    }

    @Test
    fun adbLinkageHistoryMigration_convertsLegacyPortEvidence() {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("last_connect_port", 43210)
            .commit()

        val repository = PreferencesRepository(context)
        repository.ensureAdbLinkageHistoryMigration(hasWritePermission = false)

        assertTrue(repository.hasAdbLinkageHistory)
    }

    @Test
    fun adbLinkageHistoryMigration_doesNotRestoreExplicitlyRevokedLinkage() {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("last_connect_port", 43210)
            .putBoolean("permission_revoked_by_user", true)
            .commit()

        val repository = PreferencesRepository(context)
        repository.ensureAdbLinkageHistoryMigration(hasWritePermission = false)

        assertFalse(repository.hasAdbLinkageHistory)
    }

    @Test
    fun explicitPermissionRevoke_clearsLinkageHistory() {
        val repository = PreferencesRepository(context)
        repository.lastConnectPort = 43210
        assertTrue(repository.hasAdbLinkageHistory)

        repository.isPermissionRevokedByUser = true

        assertFalse(repository.hasAdbLinkageHistory)
    }

    private fun clearPreferences() {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private companion object {
        const val PREF_NAME = "galaxy_camera_mute_prefs"
    }
}
