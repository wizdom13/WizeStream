/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Wake callers immediately when an isolated process dies or loses its grant. */
internal class PluginSandboxCalls {
    private val pending = mutableSetOf<FutureTask<*>>()
    private var retired = false

    fun <T> await(executor: Executor, timeoutSeconds: Long, operation: Callable<T>): T {
        val task = FutureTask(operation)
        synchronized(this) {
            if (retired) throw CancellationException()
            pending.add(task)
        }
        try {
            // Retirement between registration and dispatch cancels the task before it can run.
            executor.execute(task)
            return task.get(timeoutSeconds, TimeUnit.SECONDS)
        } finally {
            task.cancel(true)
            synchronized(this) { pending.remove(task) }
        }
    }

    fun retire() {
        val tasks = synchronized(this) {
            retired = true
            pending.toList().also { pending.clear() }
        }
        // Do not hold the registry lock while interrupting a worker. A synchronous Binder
        // call may ignore interruption, but its waiting caller no longer needs to time out.
        tasks.forEach { it.cancel(true) }
    }
}
