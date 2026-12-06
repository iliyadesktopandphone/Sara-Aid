package com.ilia.saraai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * سرویس دسترسی‌پذیری: به سارا اجازه می‌دهد کارهای سیستمی (خانه، برگشت، قفل، اسکرین‌شات و...) را انجام دهد.
 * کاربر باید آن را دستی در تنظیمات ▸ دسترسی‌پذیری روشن کند. محتوای صفحه خوانده نمی‌شود.
 */
class SaraAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SaraAccessibilityService? = null
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}
}
