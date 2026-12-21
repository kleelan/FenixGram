# CMake wiring for the Rust JNI staticlib (`tmessages-jni` v0.3.0).
#
# Include this from TMessagesProj/jni/CMakeLists.txt after the ${NATIVE_LIB}
# target has been created, and use `jni_onload_stub.c` in place of `jni.c`.
#
# Rather than wrapping the entire Rust archive in --whole-archive (which pulls
# duplicate compiler-builtins symbols that conflict with other Rust staticlibs
# such as tlottie/wallet-engine), we force-retain the exact exported JNI and
# linker-wrap symbols via `-Wl,-u,<symbol>`.

set(RUST_JNI_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../rust-jni"
    CACHE PATH "Path to the rust-jni workspace")

set(RUST_JNI_ARCHIVE
    "${RUST_JNI_DIR}/android/prebuilt/${ANDROID_ABI}/libtmessages.a")

if (NOT EXISTS "${RUST_JNI_ARCHIVE}")
    message(FATAL_ERROR
        "Rust JNI archive not found: ${RUST_JNI_ARCHIVE}\n"
        "Run python rust-jni/android/build_android.py (or let Gradle run it automatically).")
endif()

add_library(tmessages_rust STATIC IMPORTED)
set_target_properties(tmessages_rust PROPERTIES
    IMPORTED_LOCATION "${RUST_JNI_ARCHIVE}")

# Dependencies referenced from Rust FFI (libyuv, libvpx, NDK bitmaps/assets, logging).
target_link_libraries(tmessages_rust INTERFACE
    yuv
    libvpx
    jnigraphics
    android
    log)

set(RUST_JNI_EXPORTS
    # Utilities — crypto, filesystem, symlinks (jni.c + utilities.cpp)
    Java_org_telegram_messenger_Utilities_aesCbcEncryption
    Java_org_telegram_messenger_Utilities_aesCbcEncryptionByteArray
    Java_org_telegram_messenger_Utilities_aesCtrDecryption
    Java_org_telegram_messenger_Utilities_aesCtrDecryptionByteArray
    Java_org_telegram_messenger_Utilities_aesIgeEncryption
    Java_org_telegram_messenger_Utilities_aesIgeEncryptionByteArray
    Java_org_telegram_messenger_Utilities_clearDir
    Java_org_telegram_messenger_Utilities_getDirSize
    Java_org_telegram_messenger_Utilities_getLastUsageFileTime
    Java_org_telegram_messenger_Utilities_pbkdf2
    Java_org_telegram_messenger_Utilities_readlink
    Java_org_telegram_messenger_Utilities_readlinkFd
    # Utilities — image & pixel pipeline (image.cpp)
    Java_org_telegram_messenger_Utilities_applyAlphaInvert
    Java_org_telegram_messenger_Utilities_applySoftLight
    Java_org_telegram_messenger_Utilities_averageBitmapColor
    Java_org_telegram_messenger_Utilities_blurBitmap
    Java_org_telegram_messenger_Utilities_calcCDT
    Java_org_telegram_messenger_Utilities_copyBitmaps
    Java_org_telegram_messenger_Utilities_drawDitheredGradient
    Java_org_telegram_messenger_Utilities_drawReplyLinePattern
    Java_org_telegram_messenger_Utilities_expandAlphaToBlack
    Java_org_telegram_messenger_Utilities_extractAlpha
    Java_org_telegram_messenger_Utilities_generateGradient
    Java_org_telegram_messenger_Utilities_generateQrBackdrop
    Java_org_telegram_messenger_Utilities_nLibyuvARGBSaleBitmap
    Java_org_telegram_messenger_Utilities_needInvert
    Java_org_telegram_messenger_Utilities_stackBlurBitmap
    # MrzRecognizer — OCR & neural network (fast-edge.cpp + genann.c + secureid_ocr.cpp)
    Java_org_telegram_messenger_MrzRecognizer_binarizeAndFindCharacters
    Java_org_telegram_messenger_MrzRecognizer_findCornerPoints
    Java_org_telegram_messenger_MrzRecognizer_performRecognition
    Java_org_telegram_messenger_MrzRecognizer_setYuvBitmapPixels
    # FenixNativeBridge — MD3 Expressive & Monochrome engine
    Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeBlurArgbRegion
    Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeBuildAdaptivePalette
    Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeBuildCustomPalette
    Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeComputeChipIndicator
    Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeComputeToolbarLayout
    Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeEnsureContrast
    Java_com_exteragram_messenger_fenix_FenixNativeBridge_nativeStepSpring
    # RustPluginBridge — plugin metadata parser & SHA-256
    Java_com_exteragram_messenger_plugins_utils_RustPluginBridge_nativeParseMetadata
    Java_com_exteragram_messenger_plugins_utils_RustPluginBridge_nativeSha256File
    Java_com_exteragram_messenger_plugins_utils_RustPluginBridge_nativeVersion
    # libvpx allocator guards (vpx_mem_wrapper.c)
    __wrap_vpx_calloc
    __wrap_vpx_free
    __wrap_vpx_malloc
    __wrap_vpx_memalign)

foreach(symbol IN LISTS RUST_JNI_EXPORTS)
    target_link_options(${NATIVE_LIB} PRIVATE "-Wl,-u,${symbol}")
endforeach()

target_link_libraries(${NATIVE_LIB} tmessages_rust)
