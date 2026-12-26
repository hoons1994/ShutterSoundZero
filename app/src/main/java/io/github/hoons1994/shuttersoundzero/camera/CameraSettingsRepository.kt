package io.github.hoons1994.shuttersoundzero.camera

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import io.github.hoons1994.shuttersoundzero.core.CscMuteManager
import io.github.hoons1994.shuttersoundzero.core.CscStateVerifier
import io.github.hoons1994.shuttersoundzero.core.adb.AdbCommandSession
import io.github.hoons1994.shuttersoundzero.core.adb.AdbConnectionResolver
import io.github.hoons1994.shuttersoundzero.core.adb.AdbShellCommands
import io.github.hoons1994.shuttersoundzero.core.coordination.CameraMuteOperationGate
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.logging.DiagnosticLogger
import io.github.muntashirakon.adb.AdbShellIdentity
import kotlinx.coroutines.CancellationException
import java.io.IOException

/** Camera policy lives here; the injected runner owns ADB serialization and resource cleanup. */
internal class CameraSettingsRepository(
    context: Context,
    private val runCommands: suspend (String, suspend AdbCommandSession.() -> Unit) -> Result<Unit>
) {
    private val context = context.applicationContext

    private fun logFailure(summary: String, error: Throwable) {
        if ((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            Log.w("CameraSettings", "$summary: ${error.message}", error)
        } else {
            Log.w("CameraSettings", "$summary (${error.javaClass.simpleName})")
        }
    }

    private suspend fun <T> diagnosed(stage: DiagnosticLogger.Stage, block: suspend () -> T): T {
        DiagnosticLogger.record(context, stage, DiagnosticLogger.Outcome.STARTED)
        try {
            return block().also { DiagnosticLogger.record(context, stage, DiagnosticLogger.Outcome.SUCCESS) }
        } catch (error: CancellationException) {
            DiagnosticLogger.record(context, stage, DiagnosticLogger.Outcome.CANCELLED)
            throw error
        } catch (error: Exception) {
            DiagnosticLogger.record(context, stage, DiagnosticLogger.Outcome.FAILURE, error)
            throw error
        }
    }

    suspend fun applyCameraMuteViaAdb(
        setupRevision: Long, connectPort: Int? = null, targetMuted: Boolean = true,
        onSearch: suspend (Int?) -> Unit = {}
    ): Result<Unit> = runCommands(
        "ADB 권한 적용 중 오류가 발생했습니다. 무선 디버깅 상태를 확인해 주세요."
    ) {
        val prefs = PreferencesRepository.getInstance(context)
        prefs.withCurrentPairingSetup(setupRevision)
        val request = prefs.pendingPairingSetup()
        // An OS grant is not evidence that a fresh code was accepted for this request.
        val reuseGrant = request?.revision == setupRevision && request.authenticated &&
            request.targetMuted == targetMuted && CscMuteManager.hasActiveLinkage(context)
        if (reuseGrant) {
            DiagnosticLogger.record(context, DiagnosticLogger.Stage.ADB_PERMISSION_REUSED, DiagnosticLogger.Outcome.INFO)
            if (alreadyApplied(targetMuted)) {
                prefs.withCurrentPairingSetup(setupRevision) {
                    requireActiveLinkage()
                    prefs.shouldMuteOnBoot = targetMuted
                }
                return@runCommands
            }
        }

        connect(connectPort, AdbConnectionResolver.SETUP_DISCOVERY_MS, onSearch)
        prefs.withCurrentPairingSetup(setupRevision)
        if (!reuseGrant) {
            val userId = AdbShellIdentity.androidUserIdForUid(context.applicationInfo.uid)
            execute(AdbShellCommands.grantWriteSecureSettings(context.packageName, userId))
            val hasPermission = CscMuteManager.hasWritePermission(context)
            prefs.withCurrentPairingSetup(setupRevision) {
                if (!hasPermission) throw IOException("WRITE_SECURE_SETTINGS 권한 부여 상태를 확인할 수 없습니다.")
                prefs.isPermissionRevokedByUser = false
            }
        }
        // Do not silently re-grant a linkage revoked while discovery was in progress.
        applyAndVerifyMute(targetMuted) {
            prefs.withCurrentPairingSetup(setupRevision)
            requireActiveLinkage()
        }
        prefs.withCurrentPairingSetup(setupRevision) { prefs.shouldMuteOnBoot = targetMuted }
    }

    suspend fun revokePermissionViaAdb(): Result<Unit> = CameraMuteOperationGate.runRequest {
        val prefs = PreferencesRepository.getInstance(context)
        val setupRevision = prefs.pairingSetupRevision
        revokePermissionViaAdb(prefs, setupRevision)
    }

    private suspend fun revokePermissionViaAdb(prefs: PreferencesRepository, setupRevision: Long): Result<Unit> = runCommands(
        "권한 연동 해제 중 오류가 발생했습니다. 무선 디버깅 상태를 확인해 주세요."
    ) {
        try {
            connect(null, 4_000)
            applyAndVerifyMute(false)
            prefs.recordVerifiedCameraTarget(false, setupRevision)
            var commandFailure: Exception? = null
            try {
                val userId = AdbShellIdentity.androidUserIdForUid(context.applicationInfo.uid)
                execute(AdbShellCommands.revokeWriteSecureSettings(context.packageName, userId))
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                commandFailure = error
                logFailure("Permission revoke command did not complete cleanly", error)
            }
            if (CscMuteManager.hasWritePermission(context)) {
                prefs.isPermissionRevokedByUser = false
                throw commandFailure ?: IOException("WRITE_SECURE_SETTINGS 권한 회수 상태를 확인할 수 없습니다.")
            }
            prefs.lastConnectPort = -1
            prefs.isPermissionRevokedByUser = true
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) {
            if (!CscMuteManager.hasWritePermission(context)) {
                prefs.lastConnectPort = -1
                prefs.isPermissionRevokedByUser = true
            }
            throw error
        }
    }

    suspend fun setCameraMute(enableMute: Boolean, onSearch: suspend (Int?) -> Unit = {}): Result<Unit> {
        val prefs = PreferencesRepository.getInstance(context)
        val setupRevision = prefs.pairingSetupRevision
        return runCommands("셔터음 설정 변경 중 오류가 발생했습니다. 무선 디버깅 상태를 확인해 주세요.") {
            diagnosed(if (enableMute) DiagnosticLogger.Stage.CSC_REAPPLY else DiagnosticLogger.Stage.CSC_RESTORE) {
                // A queued action can outlive the permission check on its originating screen.
                requireActiveLinkage()
                if (!alreadyApplied(enableMute)) {
                    connect(null, 4_000, onSearch)
                    applyAndVerifyMute(enableMute) { requireActiveLinkage() }
                }
                requireActiveLinkage()
                prefs.recordVerifiedCameraTarget(enableMute, setupRevision)
            }
        }
    }

    private fun alreadyApplied(target: Boolean): Boolean {
        if (CscMuteManager.readCscMutedState(context) != target) return false
        DiagnosticLogger.record(context, DiagnosticLogger.Stage.CSC_ALREADY_APPLIED, DiagnosticLogger.Outcome.INFO)
        return true
    }

    private fun requireActiveLinkage() {
        if (!CscMuteManager.hasActiveLinkage(context)) {
            throw SecurityException("Camera permission linkage is no longer active")
        }
    }

    private suspend fun AdbCommandSession.applyAndVerifyMute(mute: Boolean, beforeWrite: () -> Unit = {}) {
        val userId = AdbShellIdentity.androidUserIdForUid(context.applicationInfo.uid)
        diagnosed(DiagnosticLogger.Stage.CSC_WRITE) {
            beforeWrite()
            execute(AdbShellCommands.setCameraMute(mute, userId))
        }
        diagnosed(DiagnosticLogger.Stage.CSC_VERIFY) {
            if (!CscStateVerifier.waitFor(mute) { CscMuteManager.readCscMutedState(context) }) {
                throw IOException("카메라 설정 적용 상태를 확인할 수 없습니다.")
            }
        }
    }

}
