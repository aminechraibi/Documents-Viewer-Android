package com.example.renderers.office

import com.example.core.rendering.OfficeEngineStatus

/**
 * Capability gate for native LibreOfficeKit Android rendering (liblo-native-code.so).
 *
 * Per the LibreOffice Android integration guide, building the native engine requires the
 * upstream LibreOffice core repository, Linux cross-compilation toolchain, and Android NDK.
 * When the native shared library is not bundled in jniLibs / Play Feature Delivery,
 * this bridge honestly reports [OfficeEngineStatus.Blocked] instead of faking previews.
 */
object LibreOfficeKitBridge {
    private const val LIB_NAME = "lo-native-code"

    val isAvailable: Boolean by lazy {
        try {
            System.loadLibrary(LIB_NAME)
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun getStatus(): OfficeEngineStatus {
        return if (isAvailable) {
            OfficeEngineStatus.Available
        } else {
            OfficeEngineStatus.Blocked(
                reason = "LibreOfficeKit native library (lib$LIB_NAME.so) is not bundled in this APK.",
                buildGuidance = "Build LibreOffice Android Viewer binaries using the upstream LibreOffice core + NDK guide documented in README.md and place the compiled .so libraries in app/src/main/jniLibs/<abi>/."
            )
        }
    }
}
