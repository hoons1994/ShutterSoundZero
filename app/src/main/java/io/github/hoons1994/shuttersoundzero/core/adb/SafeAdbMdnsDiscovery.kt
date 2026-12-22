package io.github.hoons1994.shuttersoundzero.core.adb

import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.DiscoveryRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import java.net.InetAddress
import java.util.concurrent.Executor

/**
 * 로컬 ADB DNS-SD 탐색을 앱 수명 주기에 맞게 중단할 수 있는 작은 NsdManager 래퍼.
 *
 * NsdManager 등록은 비동기이므로 start 직후 stop하면 onDiscoveryStarted가 뒤늦게 올 수 있다.
 * 이 클래스는 stop 의도를 보존하고 등록 완료 콜백에서 즉시 중단해 orphan discovery를 막는다.
 */
internal class SafeAdbMdnsDiscovery(
    context: Context,
    private val serviceType: String,
    private val onFailure: (Int) -> Unit = {},
    private val onLost: (String) -> Unit = {},
    private val onServiceFound: () -> Unit = {},
    private val onFailureDetail: (AdbDiscoveryReason, Int?) -> Unit = { _, _ -> },
    private val onStarted: () -> Unit = {},
    private val mode: AdbDiscoveryMode = AdbDiscoveryMode.DEFAULT,
    private val onDiscovered: (InetAddress, Int, String) -> Unit
) {
    companion object {
        private const val TAG = "SafeAdbMdnsDiscovery"
    }

    private val nsdManager = context.applicationContext
        .getSystemService(Context.NSD_SERVICE) as? NsdManager
        ?: error("NsdManager is unavailable")
    private val registration = MdnsDiscoveryRegistration()
    private val callbackExecutor = Executor { it.run() }
    private var stopInfoCallback: (() -> Unit)? = null
    private val services = MdnsServicePresence()
    private val failures = MdnsDiscoveryFailureReporter(onFailureDetail, onFailure)
    private val resolver: AdbNsdResolver = if (Build.VERSION.SDK_INT <= 33) {
        LegacyNsdResolver.get(context.applicationContext)
    } else {
        SharedNsdResolver.get(nsdManager)
    }
    private val resolutionOwner = Any()

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(regType: String) {
            started()
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            registration.requestStop()
            services.clear()
            registration.onStartFailed()
            resolver.cancel(resolutionOwner)
            failures.report(AdbDiscoveryReason.START_FAILED, errorCode)
            Log.w(TAG, "mDNS discovery start failed ($errorCode)")
        }

        override fun onDiscoveryStopped(serviceType: String) {
            registration.requestStop()
            services.clear()
            registration.onDiscoveryStopped()
            resolver.cancel(resolutionOwner)
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            // 플랫폼이 이미 등록을 정리한 경우도 있으므로 앱 상태는 중단된 것으로 닫는다.
            registration.onDiscoveryStopped()
            Log.w(TAG, "mDNS discovery stop failed ($errorCode)")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (!registration.shouldDeliverCallbacks()) return
            onServiceFound()
            resolve(serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            resolver.cancel(resolutionOwner, serviceInfo)
            val key = serviceInfo.discoveryKey()
            services.lost(key) {
                if (registration.shouldDeliverCallbacks()) onLost(key)
            }
        }
    }

    fun start() {
        registration.begin()
        try {
            val type = "_${serviceType}._tcp"
            when {
                mode == AdbDiscoveryMode.SERVICE_INFO && Build.VERSION.SDK_INT >= 37 -> startServiceInfo(type)
                mode == AdbDiscoveryMode.WIFI && Build.VERSION.SDK_INT >= 33 -> {
                    val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
                    nsdManager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, wifi, callbackExecutor, discoveryListener)
                }
                else -> nsdManager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            }
        } catch (e: RuntimeException) {
            registration.onStartFailed()
            throw e
        }
    }

    private fun started() {
        if (registration.onDiscoveryStarted()) stopRegisteredDiscovery()
        else if (registration.shouldDeliverCallbacks()) onStarted()
    }

    // API 37 can deliver service updates directly without using the shared resolveService queue.
    // Only used for a one-shot connect lookup, never as the pairing-code listener.
    @RequiresApi(37)
    private fun startServiceInfo(type: String) {
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistered() = started()

            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                if (!registration.shouldDeliverCallbacks()) return
                registration.onStartFailed()
                failures.report(AdbDiscoveryReason.START_FAILED, errorCode)
            }

            override fun onServiceInfoCallbackUnregistered() {
                registration.requestStop()
                registration.onDiscoveryStopped()
            }
            override fun onServiceLost() = Unit

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                if (!registration.shouldDeliverCallbacks()) return
                onServiceFound()
                deliverLocalEndpoint(serviceInfo, serviceInfo.discoveryKey())
            }
        }
        stopInfoCallback = { nsdManager.unregisterServiceInfoCallback(callback) }
        nsdManager.registerServiceInfoCallback(DiscoveryRequest.Builder(type).build(), callbackExecutor, callback)
    }

    fun stop() {
        val stopDiscovery = registration.requestStop()
        services.clear()
        resolver.cancel(resolutionOwner)
        if (stopDiscovery) {
            stopRegisteredDiscovery()
        }
    }

    private fun stopRegisteredDiscovery() {
        try {
            stopInfoCallback?.invoke() ?: nsdManager.stopServiceDiscovery(discoveryListener)
        } catch (e: IllegalArgumentException) {
            // 등록 완료/해제 콜백과 플랫폼 내부 상태가 엇갈린 경우에도 재사용하지 않도록 닫는다.
            registration.onDiscoveryStopped()
            Log.w(TAG, "mDNS discovery was already unregistered")
        } catch (e: RuntimeException) {
            registration.onDiscoveryStopped()
            Log.w(TAG, "Unable to stop mDNS discovery (${e.javaClass.simpleName})")
        }
    }

    @Suppress("DEPRECATION")
    private fun deliverLocalEndpoint(info: NsdServiceInfo, key: String) {
        if (!registration.shouldDeliverCallbacks()) return
        val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
        if (addresses.isEmpty() || info.port !in 1..65535) {
            failures.report(AdbDiscoveryReason.INVALID_ENDPOINT, null)
            return
        }
        val local = LocalAdbEndpointPolicy.firstLocalAddress(addresses)
        if (local == null) failures.report(AdbDiscoveryReason.NO_LOCAL_ENDPOINT, null)
        else if (registration.shouldDeliverCallbacks()) onDiscovered(local, info.port, key)
    }

    private fun resolve(serviceInfo: NsdServiceInfo) {
        val key = serviceInfo.discoveryKey()
        val token = services.found(key)
        resolver.resolve(
            resolutionOwner,
            serviceInfo,
            isActive = registration::shouldDeliverCallbacks,
            onResolved = { resolved ->
                services.deliverIfCurrent(key, token) {
                    deliverLocalEndpoint(resolved, key)
                }
            },
            onFailure = { errorCode ->
                services.deliverIfCurrent(key, token) {
                    if (registration.shouldDeliverCallbacks()) {
                        Log.w(TAG, "mDNS resolution failed ($errorCode)")
                        failures.report(AdbDiscoveryReason.RESOLVE_FAILED, errorCode)
                    }
                }
            }
        )
    }

}
