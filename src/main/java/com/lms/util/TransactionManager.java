package com.lms.util;

import com.lms.config.DatabaseConfig;
import com.lms.exception.DatabaseOperationException;
import com.lms.exception.DuplicateKeyException;
import com.lms.exception.LmsException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Reusable JDBC Transaction Manager.
 * Demonstrates:
 * 1. Template Method / Callback Pattern for transaction demarcation.
 * 2. Guaranteed ACID semantics (setAutoCommit(false), commit, rollback).
 * 3. Bounded retry handling for transient failures: MySQL Deadlock (1213 / 40001), Lock Wait Timeout (1205),
 *    and transient connection errors (SQLState class 08 / MySQL 1040, 1053, 2006, 2013) with exponential backoff & jitter.
 * 4. Exception suppression chaining (ex.addSuppressed(rollbackEx)).
 * 5. Vendor-specific duplicate key isolation (MySQL vendor code 1062 vs generic 23000).
 */
public final class TransactionManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(TransactionManager.class);
    public static final int MAX_TRANSIENT_RETRIES = 3;
    private static final long BASE_BACKOFF_MS = 40L;
    private static final long MAX_JITTER_MS = 25L;
    private static final Set<Integer> TRANSIENT_MYSQL_ERROR_CODES = Set.of(
            1213, // ER_LOCK_DEADLOCK
            1205, // ER_LOCK_WAIT_TIMEOUT
            1040, // ER_CON_COUNT_ERROR (Too many connections)
            1053, // ER_SERVER_SHUTDOWN
            1158, 1159, 1160, 1161, // Net read/write transient communication errors
            2006, // CR_SERVER_GONE_ERROR
            2013  // CR_SERVER_LOST
    );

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
        int attempts = 0;
        while (true) {
            attempts++;
            Connection conn = null;
            try {
                conn = DatabaseConfig.getConnection();
                conn.setAutoCommit(false);

                T result = action.doInTransaction(conn);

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
                    // Check for bounded retry on transient failures (deadlock, lock wait timeout, connection/link errors)
                    if (isTransientFailure(sqlEx)) {
                        if (attempts <= MAX_TRANSIENT_RETRIES) {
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
                        LOGGER.error("Transaction failed after exhausting {} bounded attempts (SQLState={}, ErrorCode={}).",
                                attempts, sqlEx.getSQLState(), sqlEx.getErrorCode());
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

    public static boolean isTransientFailure(SQLException ex) {
        if (ex == null) {
            return false;
        }
        if (ex instanceof SQLTransientException) {
            return true;
        }
        String state = ex.getSQLState();
        int errorCode = ex.getErrorCode();
        // Serialization failure (40001), PostgreSQL/H2 deadlock (40P01), or JDBC class 08 connection errors
        if (state != null && ("40001".equals(state) || "40P01".equals(state) || state.startsWith("08"))) {
            return true;
        }
        return TRANSIENT_MYSQL_ERROR_CODES.contains(errorCode);
    }
}
