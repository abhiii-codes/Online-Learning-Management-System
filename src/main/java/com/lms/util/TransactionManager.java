package com.lms.util;

import com.lms.config.DatabaseConfig;
import com.lms.exception.DatabaseOperationException;
import com.lms.exception.DuplicateKeyException;
import com.lms.exception.LmsException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientConnectionException;
import java.sql.SQLTransientException;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Reusable JDBC Transaction Manager.
 * Demonstrates:
 * 1. Template Method / Callback Pattern for transaction demarcation.
 * 2. Guaranteed ACID semantics (setAutoCommit(false), commit, rollback).
 * 3. Bounded retry handling for transient failures: Deadlocks (1213 / 40001 / 40P01)
 *    and pre-commit transient connection errors (SQLState class 08 / MySQL 1040, 1053, 1158-1161, 2006, 2013)
 *    with exponential backoff, jitter, and a wall-clock retry budget.
 *    Lock-wait timeout (1205) and commit-phase connection drops are NOT retried to avoid blocking
 *    requests or duplicating already-committed writes.
 * 4. Exception suppression chaining (ex.addSuppressed(rollbackEx)).
 * 5. Vendor-specific duplicate key isolation (MySQL vendor code 1062 vs generic 23000).
 */
public final class TransactionManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(TransactionManager.class);
    public static final int MAX_TRANSIENT_RETRIES = 3;
    public static final long MAX_RETRY_ELAPSED_MS = 5000L;
    private static final long BASE_BACKOFF_MS = 40L;
    private static final long MAX_JITTER_MS = 25L;
    private static final Set<Integer> CONNECTION_FAILURE_MYSQL_CODES = Set.of(
            1040, // ER_CON_COUNT_ERROR (Too many connections)
            1053, // ER_SERVER_SHUTDOWN
            1158, 1159, 1160, 1161, // Net read/write transient communication errors
            2006, // CR_SERVER_GONE_ERROR
            2013  // CR_SERVER_LOST
    );
    private static final Set<Integer> TRANSIENT_MYSQL_ERROR_CODES = Set.of(
            1213, // ER_LOCK_DEADLOCK
            1040,
            1053,
            1158, 1159, 1160, 1161,
            2006,
            2013
    );

    @FunctionalInterface
    public interface ConnectionSupplier {
        Connection getConnection() throws SQLException;
    }

    @FunctionalInterface
    public interface TransactionCallback<T> {
        T doInTransaction(Connection conn) throws SQLException, LmsException;
    }

    @FunctionalInterface
    public interface TransactionVoidCallback {
        void doInTransaction(Connection conn) throws SQLException, LmsException;
    }

    private TransactionManager() {}

    public static <T> T execute(TransactionCallback<T> action) {
        return execute(DatabaseConfig::getConnection, action);
    }

    public static <T> T execute(ConnectionSupplier connectionSupplier, TransactionCallback<T> action) {
        int attempts = 0;
        final long startNanos = System.nanoTime();
        while (true) {
            attempts++;
            Connection conn = null;
            boolean committing = false;
            try {
                conn = connectionSupplier.getConnection();
                conn.setAutoCommit(false);

                T result = action.doInTransaction(conn);

                committing = true;
                conn.commit();
                return result;
            } catch (Throwable t) {
                if (conn != null) {
                    try {
                        conn.rollback();
                    } catch (SQLException rollbackEx) {
                        t.addSuppressed(rollbackEx);
                        LOGGER.error("Rollback failed during transaction abort", rollbackEx);
                    }
                }

                // Unwrap any SQLException in the cause chain (even if wrapped by DAOs in DatabaseOperationException)
                SQLException sqlEx = extractSqlException(t);
                if (sqlEx != null) {
                    // Never retry a connection failure during commit: the server may have already committed,
                    // so retrying could duplicate non-idempotent writes.
                    if (committing && isConnectionFailure(sqlEx)) {
                        LOGGER.error("Connection failure during commit (SQLState={}, ErrorCode={}); refusing retry because commit outcome is unknown.",
                                sqlEx.getSQLState(), sqlEx.getErrorCode());
                        throw new DatabaseOperationException("Transaction outcome unknown due to connection failure during commit", t);
                    }

                    // Check for bounded retry on transient failures (deadlock or pre-commit connection errors)
                    if (isTransientFailure(sqlEx)) {
                        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
                        if (attempts <= MAX_TRANSIENT_RETRIES && elapsedMs < MAX_RETRY_ELAPSED_MS) {
                            long jitter = ThreadLocalRandom.current().nextLong(MAX_JITTER_MS + 1);
                            long backoffMs = (BASE_BACKOFF_MS * (1L << (attempts - 1))) + jitter;
                            LOGGER.warn("Transient transaction failure detected (SQLState={}, ErrorCode={}). Retrying (Attempt {}/{}) after {}ms backoff.",
                                    sqlEx.getSQLState(), sqlEx.getErrorCode(), attempts, MAX_TRANSIENT_RETRIES + 1, backoffMs);
                            try {
                                Thread.sleep(backoffMs);
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                throw new DatabaseOperationException("Transaction retry interrupted during backoff", ie);
                            }
                            continue;
                        }
                        LOGGER.error("Transaction aborted after {} attempts ({}ms elapsed) (SQLState={}, ErrorCode={}).",
                                attempts, elapsedMs, sqlEx.getSQLState(), sqlEx.getErrorCode());
                    }

                    // Duplicate key check: MySQL vendor code 1062, or H2/PostgreSQL SQLState 23505.
                    if (sqlEx.getErrorCode() == 1062 || "23505".equals(sqlEx.getSQLState())) {
                        throw new DuplicateKeyException("Duplicate record detected: " + sqlEx.getMessage(), sqlEx);
                    }
                }

                if (t instanceof LmsException lmsEx) {
                    throw lmsEx;
                } else if (t instanceof RuntimeException rtEx) {
                    throw rtEx;
                } else if (t instanceof Error err) {
                    throw err;
                } else {
                    throw new DatabaseOperationException("Transaction failed: " + t.getMessage(), t);
                }
            } finally {
                if (conn != null) {
                    try {
                        conn.setAutoCommit(true);
                    } catch (SQLException autoCommitEx) {
                        LOGGER.debug("Could not reset auto-commit before closing connection: {}", autoCommitEx.getMessage());
                    }
                    try {
                        conn.close();
                    } catch (SQLException closeEx) {
                        LOGGER.error("Failed to close connection", closeEx);
                    }
                }
            }
        }
    }

    public static SQLException extractSqlException(Throwable t) {
        Throwable curr = t;
        while (curr != null) {
            if (curr instanceof SQLException) {
                return (SQLException) curr;
            }
            curr = curr.getCause();
        }
        return null;
    }

    public static void executeVoid(TransactionVoidCallback action) {
        execute(conn -> {
            action.doInTransaction(conn);
            return null;
        });
    }

    public static boolean isConnectionFailure(SQLException ex) {
        if (ex == null) {
            return false;
        }
        if (ex instanceof SQLTransientConnectionException || ex instanceof java.sql.SQLNonTransientConnectionException) {
            return true;
        }
        String state = ex.getSQLState();
        if (state != null && state.startsWith("08")) {
            return true;
        }
        return CONNECTION_FAILURE_MYSQL_CODES.contains(ex.getErrorCode());
    }

    public static boolean isTransientFailure(SQLException ex) {
        if (ex == null || ex instanceof SQLTimeoutException) {
            return false;
        }
        String state = ex.getSQLState();
        int errorCode = ex.getErrorCode();
        // Serialization / deadlock failure (40001 / 40P01) or JDBC class 08 connection errors
        if (state != null && ("40001".equals(state) || "40P01".equals(state) || state.startsWith("08"))) {
            return true;
        }
        if (TRANSIENT_MYSQL_ERROR_CODES.contains(errorCode)) {
            return true;
        }
        return ex instanceof SQLTransientException && errorCode != 1205;
    }
}
