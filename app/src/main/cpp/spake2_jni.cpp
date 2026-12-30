/*
 * Copyright (C) 2021 Muntashir Al-Islam
 *
 * Licensed according to the LICENSE file in this repository.
 */

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <jni.h>

#include <spake2/spake2.h>
#include <spake2/secure_random.h>

#ifndef nullptr
#define nullptr NULL
#endif

static jlong Spake2Context_AllocNewContext(JNIEnv *env, jclass clazz, jint myRole, jbyteArray myName, jbyteArray theirName) {
    if (!myName || !theirName) return 0;
    spake2_role_t my_role = myRole == 0 ? spake2_role_alice : spake2_role_bob;
    auto my_len = env->GetArrayLength(myName);
    auto my_name = env->GetByteArrayElements(myName, nullptr);
    if (my_name == nullptr) return 0;
    auto their_len = env->GetArrayLength(theirName);
    auto their_name = env->GetByteArrayElements(theirName, nullptr);
    if (their_name == nullptr) {
        // Releasing an acquired array is permitted with a pending exception.
        env->ReleaseByteArrayElements(myName, my_name, JNI_ABORT);
        return 0;
    }

    struct spake2_ctx_st *ctx = SPAKE2_CTX_new(my_role, (uint8_t *) my_name, my_len, (uint8_t *) their_name, their_len);
    env->ReleaseByteArrayElements(myName, my_name, JNI_ABORT);
    env->ReleaseByteArrayElements(theirName, their_name, JNI_ABORT);
    if (ctx == nullptr) {
        printf("Couldn't create SPAKE2 context");
        return 0;
    }
    return (jlong) ctx;
}

// Always erase the native output, including allocation failures with a pending exception.
static jbyteArray copyAndClear(JNIEnv *env, uint8_t *buffer, size_t capacity, size_t length, int status) {
    jbyteArray result = nullptr;
    if (status == 1 && length == capacity) {
        result = env->NewByteArray((jsize)length);
        if (result) env->SetByteArrayRegion(result, 0, (jsize)length, (jbyte *)buffer);
    }
    spake2_clear(buffer, capacity);
    return result;
}

static jbyteArray Spake2Context_GenerateMessage(JNIEnv *env, jclass clazz, jlong ctxPtr, jbyteArray password) {
    if (!ctxPtr || !password) return nullptr;
    struct spake2_ctx_st *ctx = (struct spake2_ctx_st *) ctxPtr;
    auto pswd_size = env->GetArrayLength(password);
    auto pswd = env->GetByteArrayElements(password, nullptr);
    if (pswd == nullptr) return nullptr;
    size_t msg_size = 0;
    uint8_t msg[SPAKE2_MAX_MSG_SIZE];
    int status = SPAKE2_generate_msg(ctx, msg, &msg_size, SPAKE2_MAX_MSG_SIZE, (uint8_t *) pswd, pswd_size);
    env->ReleaseByteArrayElements(password, pswd, JNI_ABORT);
    return copyAndClear(env, msg, sizeof(msg), msg_size, status);
}

static jbyteArray Spake2Context_ProcessMessage(JNIEnv *env, jclass clazz, jlong ctxPtr, jbyteArray theirMessage) {
    if (!ctxPtr || !theirMessage) return nullptr;
    struct spake2_ctx_st *ctx = (struct spake2_ctx_st *) ctxPtr;
    auto their_msg_len = env->GetArrayLength(theirMessage);
    auto their_msg = env->GetByteArrayElements(theirMessage, nullptr);
    if (their_msg == nullptr) return nullptr;
    size_t key_material_len = 0;
    uint8_t key_material[SPAKE2_MAX_KEY_SIZE];
    int status = SPAKE2_process_msg(ctx, key_material, &key_material_len, SPAKE2_MAX_KEY_SIZE, (uint8_t *) their_msg, their_msg_len);
    env->ReleaseByteArrayElements(theirMessage, their_msg, JNI_ABORT);
    return copyAndClear(env, key_material, sizeof(key_material), key_material_len, status);
}

static void Spake2Context_Destroy(JNIEnv *env, jclass clazz, jlong ctxPtr) {
    struct spake2_ctx_st *ctx = (struct spake2_ctx_st *) ctxPtr;
#ifdef SPAKE2_RANDOM_TESTING
    spake2_test_on_destroy();
#endif
    SPAKE2_CTX_free(ctx);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    JNIEnv *env = nullptr;

    if (vm->GetEnv((void **) &env, JNI_VERSION_1_6) != JNI_OK)
        return JNI_ERR;

    // JNI's legacy ABI uses char* for read-only method names and signatures.
    const JNINativeMethod methods_Spake2Context[] = {
            {const_cast<char *>("allocNewContext"), const_cast<char *>("(I[B[B)J"),
                    (void *) Spake2Context_AllocNewContext},
            {const_cast<char *>("generateMessage"), const_cast<char *>("(J[B)[B"),
                    (void *) Spake2Context_GenerateMessage},
            {const_cast<char *>("processMessage"), const_cast<char *>("(J[B)[B"),
                    (void *) Spake2Context_ProcessMessage},
            {const_cast<char *>("destroy"), const_cast<char *>("(J)V"),
                    (void *) Spake2Context_Destroy},
    };

    jclass context = env->FindClass("io/github/muntashirakon/crypto/spake2/Spake2Context");
    if (!context) return JNI_ERR;
    if (env->RegisterNatives(context, methods_Spake2Context,
                             sizeof(methods_Spake2Context) / sizeof(JNINativeMethod)) != JNI_OK) {
        return JNI_ERR;
    }

    return JNI_VERSION_1_6;
}
