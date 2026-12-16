# CMake wiring for the Rust JNI staticlib.
#
# Include this from TMessagesProj/jni/CMakeLists.txt AFTER the ${NATIVE_LIB}
# target has been created, and add `jni_onload_stub.c` in place of `jni.c`.
# It pulls in the per-ABI libtmessages.a produced by android/build-android.sh.
#
# The archive is linked normally (without --whole-archive so it coexists cleanly
# with libtlottie.a and libwallet_engine.a without duplicating compiler_builtins
# or std runtime objects) while forcing all exported Java_* entry points via -Wl,-u
# so ld.lld pulls the tmessages-jni objects into the shared library. The existing
# exports.map version script still hides every non-`Java_*` symbol.

set(RUST_JNI_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../rust-jni"
    CACHE PATH "Path to the rust-jni workspace")

set(RUST_JNI_ARCHIVE
    "${RUST_JNI_DIR}/android/prebuilt/${ANDROID_ABI}/libtmessages.a")

if (NOT EXISTS "${RUST_JNI_ARCHIVE}")
    message(FATAL_ERROR
        "Rust JNI archive not found: ${RUST_JNI_ARCHIVE}\n"
        "Run rust-jni/android/build-android.sh first (ABIs: ${ANDROID_ABI}).")
endif()

add_library(tmessages_rust STATIC IMPORTED)
set_target_properties(tmessages_rust PROPERTIES
    IMPORTED_LOCATION "${RUST_JNI_ARCHIVE}")

target_link_libraries(${NATIVE_LIB} tmessages_rust)
target_link_options(${NATIVE_LIB} PRIVATE
    -Wl,-u,Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeBlurArgbRegion
    -Wl,-u,Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeComputeChipIndicator
    -Wl,-u,Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeComputeToolbarLayout
    -Wl,-u,Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeStepSpring
    -Wl,-u,Java_org_telegram_messenger_Utilities_aesCbcEncryption
    -Wl,-u,Java_org_telegram_messenger_Utilities_aesCbcEncryptionByteArray
    -Wl,-u,Java_org_telegram_messenger_Utilities_aesCtrDecryption
    -Wl,-u,Java_org_telegram_messenger_Utilities_aesCtrDecryptionByteArray
    -Wl,-u,Java_org_telegram_messenger_Utilities_aesIgeEncryption
    -Wl,-u,Java_org_telegram_messenger_Utilities_aesIgeEncryptionByteArray
    -Wl,-u,Java_org_telegram_messenger_Utilities_clearDir
    -Wl,-u,Java_org_telegram_messenger_Utilities_getDirSize
    -Wl,-u,Java_org_telegram_messenger_Utilities_getLastUsageFileTime
    -Wl,-u,Java_org_telegram_messenger_Utilities_pbkdf2)
