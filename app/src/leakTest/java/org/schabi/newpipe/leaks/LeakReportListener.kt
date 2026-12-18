package org.schabi.newpipe.leaks

import android.os.Build
import android.os.SystemClock
import android.util.Log
import leakcanary.LeakAssertions
import leakcanary.SkipLeakDetection
import org.junit.runner.Description
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener

/** Opt-in listener for the separate, disposable instrumentation runner only. */
class LeakReportListener : RunListener() {
    private var failed = false

    override fun testStarted(description: Description) {
        failed = false
    }

    override fun testFailure(failure: Failure) {
        failed = true
    }

    override fun testAssumptionFailure(failure: Failure) {
        failed = true
    }

    override fun testFinished(description: Description) {
        if (Build.VERSION.SDK_INT !in 28..35 || failed) return
        val owner = description.testClass ?: return
        if (owner.name == "org.schabi.newpipe.info_list.RetiredInfoListLeakTest") return
        val tag = "WizeStreamAudit"
        if (SkipLeakDetection.shouldSkipTest(description, tag) ||
            SkipLeakDetection.shouldSkipTest(description.displayName, owner.getAnnotation(SkipLeakDetection::class.java), tag)
        ) {
            return
        }
        val started = SystemClock.elapsedRealtime()
        val result = try {
            LeakAssertions.assertNoLeaks(tag)
            "passed"
        } catch (error: AssertionError) {
            "assertion:" + error.javaClass.simpleName
        } catch (error: Exception) {
            "analysis_error:" + error.javaClass.simpleName
        }
        // Do not archive heap contents, assertion messages, test parameters or device logs.
        val method = description.methodName.orEmpty().substringBefore('[').takeWhile { it.isLetterOrDigit() || it == '_' }
        val duration = SystemClock.elapsedRealtime() - started
        Log.i(tag, "${owner.name}#$method $result ${duration}ms")
    }
}
