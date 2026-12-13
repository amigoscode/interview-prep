package com.amigoscode.scheduling.deploy;

import com.amigoscode.scheduling.job.AdvisoryLockReminderJob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Counts what the job did, straight from the database. Used by ./demo and the tests. */
public final class Report {

    private final Db db;

    public Report(Db db) {
        this.db = db;
    }

    /** Rows in email_outbox: emails customers received. */
    public int reminders() {
        return count("select count(*) from email_outbox");
    }

    /** Invoices that should get exactly one reminder. */
    public int overdueInvoices(LocalDate today) {
        return count("select count(*) from invoice where paid_at is null and due_date < '" + today + "'");
    }

    /** Reminders beyond the first, per invoice, added up. 0 means nobody got the same reminder twice. */
    public int duplicates() {
        return count("""
                select coalesce(sum(n - 1), 0) from (
                    select count(*) as n from email_outbox group by invoice_id
                ) per_invoice
                """);
    }

    /** Invoices that got at least one reminder. */
    public int invoicesReminded() {
        return count("select count(distinct invoice_id) from email_outbox");
    }

    /** How many reminders each instance sent, in instance order. Instances that sent none are left out. */
    public Map<String, Integer> remindersBySender() {
        Map<String, Integer> bySender = new LinkedHashMap<>();
        try (Connection connection = db.connect("report");
             PreparedStatement query = connection.prepareStatement(
                     "select sent_by, count(*) from email_outbox group by sent_by order by sent_by");
             ResultSet result = query.executeQuery()) {
            while (result.next()) {
                bySender.put(result.getString(1), result.getInt(2));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return bySender;
    }

    /** An advisory lock in pg_locks, with the session that holds it (or waits for it). */
    public record AdvisoryLock(int pid, String holder, String sessionState, boolean granted) {
    }

    /** Every advisory lock on the reminder job's key, from pg_locks. */
    public List<AdvisoryLock> advisoryLocks() {
        List<AdvisoryLock> locks = new ArrayList<>();
        try (Connection connection = db.connect("report");
             PreparedStatement query = connection.prepareStatement("""
                     select l.pid, a.application_name, a.state, l.granted
                       from pg_locks l
                       join pg_stat_activity a on a.pid = l.pid
                      where l.locktype = 'advisory'
                        and l.objid = ?
                      order by l.pid
                     """)) {
            query.setLong(1, AdvisoryLockReminderJob.LOCK_KEY);
            try (ResultSet result = query.executeQuery()) {
                while (result.next()) {
                    locks.add(new AdvisoryLock(result.getInt(1), result.getString(2), result.getString(3), result.getBoolean(4)));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return locks;
    }

    /** A row of the shedlock table. */
    public record ShedLockRow(String name, String lockedBy, Instant lockedAt, Instant lockUntil) {
    }

    public Optional<ShedLockRow> shedLock(String name) {
        try (Connection connection = db.connect("report");
             PreparedStatement query = connection.prepareStatement(
                     "select name, locked_by, locked_at, lock_until from shedlock where name = ?")) {
            query.setString(1, name);
            try (ResultSet result = query.executeQuery()) {
                if (!result.next()) {
                    return Optional.empty();
                }
                return Optional.of(new ShedLockRow(result.getString(1), result.getString(2),
                        result.getObject(3, OffsetDateTime.class).toInstant(),
                        result.getObject(4, OffsetDateTime.class).toInstant()));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The pids of this instance's connections that are sitting idle in its pool right now. */
    public List<Integer> idleConnections(String instance) {
        List<Integer> pids = new ArrayList<>();
        try (Connection connection = db.connect("report");
             PreparedStatement query = connection.prepareStatement(
                     "select pid from pg_stat_activity where application_name = ? and state = 'idle' order by pid")) {
            query.setString(1, instance);
            try (ResultSet result = query.executeQuery()) {
                while (result.next()) {
                    pids.add(result.getInt(1));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return pids;
    }

    /**
     * Waits until none of these sessions exist any more. A pool closes connections on a background
     * thread, so they disappear a moment after they were retired.
     */
    public void awaitGone(List<Integer> pids) {
        if (pids.isEmpty()) {
            return;
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        String list = pids.stream().map(String::valueOf).collect(Collectors.joining(","));
        while (count("select count(*) from pg_stat_activity where pid in (" + list + ")") > 0) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("sessions " + list + " were still there after 30 seconds");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    public int count(String sql) {
        try (Connection connection = db.connect("report");
             PreparedStatement query = connection.prepareStatement(sql);
             ResultSet result = query.executeQuery()) {
            result.next();
            return result.getInt(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
