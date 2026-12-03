package com.example.netstress.core.safety

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-scoped in-memory safety registry.
 * Intentionally NOT persisted to disk so ownership confirmation is required
 * again on every fresh app launch.
 */
class SessionSafetyStore {

    private val _ownershipAcknowledged = MutableStateFlow(false)
    val ownershipAcknowledged: StateFlow<Boolean> = _ownershipAcknowledged.asStateFlow()

    private val _authorizedTargets = MutableStateFlow<Set<String>>(emptySet())
    val authorizedTargets: StateFlow<Set<String>> = _authorizedTargets.asStateFlow()

    fun acknowledgeOwnership() {
        _ownershipAcknowledged.value = true
    }

    fun revokeOwnershipAcknowledgement() {
        _ownershipAcknowledged.value = false
    }

    fun registerScannedTargets(ips: Collection<String>, gatewayIp: String?) {
        _authorizedTargets.update { current ->
            buildSet {
                addAll(current)
                ips.filter { NetworkGuardrailEngine.isTargetAllowedIp(it, gatewayIp) }
                    .forEach { add(it) }
                if (!gatewayIp.isNullOrBlank()) {
                    add(gatewayIp.trim())
                }
            }
        }
    }

    fun registerManualTarget(ip: String, gatewayIp: String?): Boolean {
        if (!NetworkGuardrailEngine.isTargetAllowedIp(ip, gatewayIp)) return false
        _authorizedTargets.update { it + ip.trim() }
        return true
    }

    fun isTargetAuthorized(ip: String, gatewayIp: String?): Boolean {
        val clean = ip.trim()
        if (!NetworkGuardrailEngine.isTargetAllowedIp(clean, gatewayIp)) return false
        return _authorizedTargets.value.contains(clean) ||
            (!gatewayIp.isNullOrBlank() && clean == gatewayIp.trim())
    }
}
