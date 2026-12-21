#include <jni.h>
#include <android/log.h>
#include "breakpad/src/client/linux/handler/exception_handler.h"
#include "breakpad/src/client/linux/handler/minidump_descriptor.h"

// `Utilities.readlink` and `Utilities.readlinkFd` are now implemented in Rust
// (`rust-jni/crates/tmessages-jni/src/jni/crypto_fs.rs`), eliminating the
// per-thread 4 KB static `PATH_MAX` buffer that used to live here.

static bool dumpCallback(const google_breakpad::MinidumpDescriptor &descriptor,
                         void *context,
                         bool succeeded) {
    __android_log_print(ANDROID_LOG_DEBUG, "tmessages",
                        "Wrote breakpad minidump at %s succeeded=%d\n",
                        descriptor.path(),
                        succeeded);
    return false;
}

extern "C"
JNIEXPORT void JNICALL
Java_org_telegram_messenger_Utilities_setupNativeCrashesListener(JNIEnv *env,
                                                                 jclass clazz,
                                                                 jstring path) {
    if (!path) {
        return;
    }
    const char *dumpPath = env->GetStringUTFChars(path, nullptr);
    if (!dumpPath) {
        return;
    }
    google_breakpad::MinidumpDescriptor descriptor(dumpPath);
    new google_breakpad::ExceptionHandler(descriptor, nullptr, dumpCallback, nullptr, true, -1);
    env->ReleaseStringUTFChars(path, dumpPath);
}
