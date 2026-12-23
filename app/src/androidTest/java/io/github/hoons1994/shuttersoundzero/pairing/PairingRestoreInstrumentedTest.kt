package io.github.hoons1994.shuttersoundzero.pairing

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hoons1994.shuttersoundzero.camera.CameraSettingsRepository
import io.github.hoons1994.shuttersoundzero.core.CscMuteManager
import io.github.hoons1994.shuttersoundzero.core.adb.AdbCommandSession
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkPermissionRequiredException
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Actual repository/CSC readback after re-pairing, using an emulator shell command session. */
class PairingRestoreInstrumentedTest {
    @Test fun supersededSetupStopsAtConnectionGrantAndCscBoundaries() = runBlocking {
        withCameraRepository { context, prefs, _ ->
            for (replaceAfter in 0..2) {
                prefs.shouldMuteOnBoot = false
                val revision = prefs.beginPairingSetup(true).revision
                var commands = 0
                val repository = CameraSettingsRepository(context) { _, operation ->
                    runCatching { operation(object : AdbCommandSession {
                        override suspend fun connect(port: Int?, timeoutMs: Long, onSearch: suspend (Int?) -> Unit) {
                            if (replaceAfter == 0) prefs.beginPairingSetup(false)
                        }
                        override suspend fun execute(command: String): String {
                            val result = shell(command)
                            if (++commands == replaceAfter) prefs.beginPairingSetup(false)
                            return result
                        }
                    }) }
                }
                val result = repository.applyCameraMuteViaAdb(targetMuted = true, setupRevision = revision)
                assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
                assertEquals(replaceAfter, commands)
                assertEquals(false, prefs.pendingPairingTarget)
                assertFalse(prefs.shouldMuteOnBoot)
            }
        }
    }

    @Test fun rePairingRestoresCscAndDisablesMuteOnBoot() = runBlocking {
        withCameraRepository { context, prefs, repository ->
            shell("settings put system ${CscMuteManager.CSC_KEY} 0")
            prefs.shouldMuteOnBoot = true
            prefs.pendingPairingTarget = false
            val revision = prefs.pairingSetupRevision
            val events = mutableListOf<PairingEvent>()
            PairingWorkflow({ 37123 }, { _, _ -> Result.success(Unit) }, { target ->
                repository.applyCameraMuteViaAdb(setupRevision = revision, targetMuted = target)
            }, targetMuted = requireNotNull(prefs.pendingPairingTarget)).run("123456", events::add)
            assertEquals(PairingEvent.ApplySucceeded, events.last())
            assertEquals("1", Settings.System.getString(context.contentResolver, CscMuteManager.CSC_KEY))
            assertFalse(prefs.shouldMuteOnBoot)
        }
    }

    @Test fun authenticatedGrantSkipsPermissionCommandAndVerifiedTargetSkipsDiscovery() = runBlocking {
        withCameraRepository { context, prefs, _ ->
            shell("pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS")
            prefs.isPermissionRevokedByUser = false
            assertTrue(CscMuteManager.hasActiveLinkage(context))
            var connections = 0
            val commands = mutableListOf<String>()
            var revokeOnConnect = false
            val repository = CameraSettingsRepository(context) { _, operation ->
                runCatching {
                    operation(object : AdbCommandSession {
                        override suspend fun connect(port: Int?, timeoutMs: Long, onSearch: suspend (Int?) -> Unit) {
                            connections++
                            if (revokeOnConnect) prefs.isPermissionRevokedByUser = true
                        }
                        override suspend fun execute(command: String): String {
                            commands += command
                            return shell(command)
                        }
                    })
                }
            }
            for (target in listOf(true, false)) {
                shell("settings put system ${CscMuteManager.CSC_KEY} ${if (target) 1 else 0}")
                val request = prefs.beginPairingSetup(target)
                prefs.recordPairingAuthenticated(request.revision)
                commands.clear()
                connections = 0
                repository.applyCameraMuteViaAdb(request.revision, targetMuted = target).getOrThrow()
                assertEquals(1, connections)
                assertTrue(commands.single().startsWith("settings --user "))
                assertEquals(target, CscMuteManager.readCscMutedState(context))
                assertEquals(target, prefs.shouldMuteOnBoot)

                repository.applyCameraMuteViaAdb(request.revision, targetMuted = target).getOrThrow()
                repository.setCameraMute(target).getOrThrow()
                assertEquals(1, connections)
                assertEquals(1, commands.size)
            }

            // The previous restore left the device unmuted. A late revocation must not grant again.
            val next = prefs.beginPairingSetup(true)
            prefs.recordPairingAuthenticated(next.revision)
            revokeOnConnect = true
            commands.clear()
            val denied = repository.applyCameraMuteViaAdb(next.revision)
            assertTrue(denied.isFailure)
            assertTrue(commands.isEmpty())
            assertTrue(prefs.isPermissionRevokedByUser)
            assertFalse(prefs.shouldMuteOnBoot)
            assertEquals(false, CscMuteManager.readCscMutedState(context))
        }
    }

    @Test fun revokedLinkageStopsQueuedChangesAndChangesWaitingForConnection() = runBlocking {
        withCameraRepository { context, prefs, _ ->
            shell("pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS")
            assertTrue(CscMuteManager.hasWritePermission(context))
            shell("settings put system ${CscMuteManager.CSC_KEY} 0")
            for (revokeBeforeConnect in listOf(true, false)) {
                prefs.isPermissionRevokedByUser = revokeBeforeConnect
                prefs.shouldMuteOnBoot = true
                val pending = prefs.beginPairingSetup(targetMuted = true)
                var connections = 0
                var writes = 0
                val repository = CameraSettingsRepository(context) { _, operation ->
                    runCatching { operation(object : AdbCommandSession {
                        override suspend fun connect(port: Int?, timeoutMs: Long, onSearch: suspend (Int?) -> Unit) {
                            connections++
                            prefs.isPermissionRevokedByUser = true
                        }
                        override suspend fun execute(command: String): String {
                            writes++
                            error("No write after revocation")
                        }
                    }) }
                }
                assertTrue(repository.setCameraMute(false).isFailure)
                assertEquals(if (revokeBeforeConnect) 0 else 1, connections)
                assertEquals(0, writes)
                assertTrue(prefs.shouldMuteOnBoot)
                assertEquals(pending, prefs.pendingPairingSetup())
            }
        }
    }

    @Test fun verifiedDirectChangeSupersedesAnOlderOppositeSetupInBothDirections() = runBlocking {
        withCameraRepository { context, prefs, repository ->
            shell("pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS")
            prefs.isPermissionRevokedByUser = false
            for (target in listOf(true, false)) {
                prefs.pendingPairingTarget = !target
                prefs.lastSetupIssue = SetupIssue.CAMERA_APPLY
                repository.setCameraMute(target).getOrThrow()
                assertEquals(target, CscMuteManager.readCscMutedState(context))
                assertEquals(target, prefs.shouldMuteOnBoot)
                assertNull(prefs.pendingPairingTarget)
                assertNull(prefs.lastSetupIssue)
            }
        }
    }

    @Test fun authenticatedRestoreSurvivesRecreationAndPermissionFailureWithoutAnotherCode() = runBlocking {
        withCameraRepository { context, prefs, repository ->
            shell("settings put system ${CscMuteManager.CSC_KEY} 0")
            prefs.shouldMuteOnBoot = true
            val request = prefs.beginPairingSetup(false)
            prefs.recordPairingAuthenticated(request.revision)

            val reloaded = PreferencesRepository(context)
            val pending = requireNotNull(reloaded.pendingPairingSetup())
            assertEquals(request.revision, pending.revision)
            assertTrue(pending.authenticated)
            assertFalse(pending.targetMuted)
            assertNull(reloaded.lastSetupIssue)

            val denied = LocalNetworkPermissionRequiredException()
            val events = mutableListOf<PairingEvent>()
            var allowed = false
            val workflow = PairingWorkflow(
                discoveredPort = { error("Apply recovery must not look for a pairing-code port") },
                pair = { _, _ -> error("Apply recovery must not submit another code") },
                applyCameraMute = { target ->
                    if (!allowed) Result.failure(denied)
                    else repository.applyCameraMuteViaAdb(pending.revision, targetMuted = target)
                },
                targetMuted = pending.targetMuted
            )
            workflow.retryApply(events::add)
            assertEquals(PairingEvent.ApplyFailed(denied), events.last())
            reloaded.lastSetupIssue = PairingFailureFeedback.forApply(denied).issue
            assertEquals(pending, PreferencesRepository(context).pendingPairingSetup())
            assertTrue(reloaded.shouldMuteOnBoot)

            allowed = true
            workflow.retryApply(events::add)
            assertEquals(PairingEvent.ApplySucceeded, events.last())
            assertEquals("1", Settings.System.getString(context.contentResolver, CscMuteManager.CSC_KEY))
            assertFalse(reloaded.shouldMuteOnBoot)
            reloaded.finishPairingSetup(pending.revision)
            assertNull(PreferencesRepository(context).pendingPairingSetup())
            assertFalse(reloaded.beginPairingSetup(true).authenticated)
        }
    }

    private suspend fun withCameraRepository(
        test: suspend (Context, PreferencesRepository, CameraSettingsRepository) -> Unit
    ) {
        assumeTrue("Only isolated emulators may change system settings",
            Build.FINGERPRINT.startsWith("generic") || Build.MODEL.contains("sdk_gphone"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsFile = context.getSharedPreferences("galaxy_camera_mute_prefs", Context.MODE_PRIVATE)
        val originalPrefs = prefsFile.all.toMap()
        val originalCsc = Settings.System.getString(context.contentResolver, CscMuteManager.CSC_KEY)
        val hadPermission = CscMuteManager.hasWritePermission(context)
        assumeTrue(originalCsc == null || originalCsc.toIntOrNull() != null)
        val prefs = PreferencesRepository.getInstance(context)
        try {
            val repository = CameraSettingsRepository(context) { _, operation ->
                runCatching { operation(object : AdbCommandSession {
                    override suspend fun connect(port: Int?, timeoutMs: Long, onSearch: suspend (Int?) -> Unit) = Unit
                    override suspend fun execute(command: String): String = shell(command)
                }) }
            }
            test(context, prefs, repository)
        } finally {
            shell(if (originalCsc == null) "settings delete system ${CscMuteManager.CSC_KEY}"
                else "settings put system ${CscMuteManager.CSC_KEY} $originalCsc")
            if (!hadPermission) shell("pm revoke ${context.packageName} android.permission.WRITE_SECURE_SETTINGS")
            val editor = prefsFile.edit().clear()
            originalPrefs.forEach { (key, value) ->
                when (value) {
                    is Boolean -> editor.putBoolean(key, value)
                    is String -> editor.putString(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            assertTrue(editor.commit())
        }
    }

    private fun shell(command: String): String =
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText() }
        }
}
