package org.schabi.newpipe.testUtil

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.util.IdentityHashMap
import java.util.concurrent.Executor
import org.junit.Assert.assertSame
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase

/** Installs a fresh database around setup, the test and cleanup, then restores the previous one. */
class TestDatabase : TestRule {
    lateinit var database: AppDatabase
        private set

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            var failure: Throwable? = null
            try {
                database = createReplacingNewPipeDatabase()
                base.evaluate()
            } catch (error: Throwable) {
                failure = error
                throw error
            } finally {
                try {
                    if (::database.isInitialized) closeReplacingNewPipeDatabase(database)
                } catch (error: Throwable) {
                    if (failure == null) throw error
                    failure.addSuppressed(error)
                }
            }
        }
    }

    companion object {
        private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply {
            isAccessible = true
        }
        private val previousDatabases = IdentityHashMap<AppDatabase, AppDatabase?>()

        /** Pair manual fixtures with [closeReplacingNewPipeDatabase], including in failing tests. */
        @JvmOverloads
        fun createReplacingNewPipeDatabase(queryExecutor: Executor? = null): AppDatabase {
            val database = Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(),
                AppDatabase::class.java
            )
                .allowMainThreadQueries()
                .apply {
                    queryExecutor?.let {
                        setQueryExecutor(it)
                        setTransactionExecutor(it)
                    }
                }
                .build()

            // Serialize with lazy initialization so an in-flight background open cannot
            // overwrite the fixture after its identity has been checked.
            synchronized(NewPipeDatabase::class.java) {
                previousDatabases[database] = databaseField.get(null) as AppDatabase?
                databaseField.set(null, database)
                assertSame(
                    "Mocking database failed!",
                    database,
                    NewPipeDatabase.getInstance(ApplicationProvider.getApplicationContext())
                )
            }

            return database
        }

        /** Restores the fixture's owner before closing it, without replacing a newer fixture. */
        fun closeReplacingNewPipeDatabase(database: AppDatabase) {
            synchronized(NewPipeDatabase::class.java) {
                if (!previousDatabases.containsKey(database)) return
                val previousDatabase = previousDatabases.remove(database)
                // If nested fixtures close out of order, their eventual restoration must skip
                // this retired database. Keep only active owners, without guessing from isOpen:
                // a valid Room database may not have opened its connection yet.
                previousDatabases.entries.forEach { entry ->
                    if (entry.value === database) entry.setValue(previousDatabase)
                }
                if (databaseField.get(null) === database) {
                    databaseField.set(null, previousDatabase)
                }
            }
            database.close()
        }
    }
}
