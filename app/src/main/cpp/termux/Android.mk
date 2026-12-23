# Termux's terminal JNI library (termux.c), rebuilt 16 KB page aligned so it loads on every arm64 phone.
LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := libtermux
LOCAL_SRC_FILES := termux.c
LOCAL_CFLAGS := -std=c11 -Wall -Wextra -Os
LOCAL_LDFLAGS := -Wl,-z,max-page-size=16384 -Wl,--gc-sections
include $(BUILD_SHARED_LIBRARY)
