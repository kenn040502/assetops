package com.portfolio.assetops.reporting;

import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.reporting.ReportDtos.DailyCount;
import com.portfolio.assetops.reporting.ReportDtos.DateField;
import com.portfolio.assetops.reporting.ReportDtos.ReportFilter;
import com.portfolio.assetops.reporting.ReportDtos.ReportRow;
import com.portfolio.assetops.reporting.ReportDtos.Summary;
import com.portfolio.assetops.reporting.ReportDtos.TechnicianSummary;
import com.portfolio.assetops.reporting.ReportDtos.Trend;
import com.portfolio.assetops.workorder.Priority;
import com.portfolio.assetops.workorder.WorkOrderStatus;
import com.portfolio.assetops.workorder.WorkOrderType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Read-only reporting queries in plain SQL. Reporting reads across modules (assets, work orders, plans,
 * inspections), and aggregate counts are clearer and cheaper as SQL than as entity graphs.
 *
 * <ul>
 *   <li>Every value is a bound parameter. The only SQL fragments chosen at run time are fixed
 *       constants: the site condition and the date column of {@link DateField}.</li>
 *   <li>Business dates become UTC instants at local midnight. Timestamps are bound and read as UTC
 *       {@link LocalDateTime}, so results do not depend on the JVM or driver time zone.</li>
 *   <li>"Overdue" uses the same definition as the work order list: OPEN, ASSIGNED or IN_PROGRESS,
 *       with a due date before the business date.</li>
 * </ul>
 */
@Service
public class ReportService {

    public static final int DEFAULT_PERIOD_DAYS = 30;
    public static final int UPCOMING_DAYS = 30;
    /** Longest period the daily trend covers. */
    public static final int MAX_TREND_DAYS = 366;
    /** Upper bound for one CSV export; narrow the filters for more. */
    public static final int MAX_EXPORT_ROWS = 50_000;

    private static final String MANAGERS = "hasAnyRole('ADMIN', 'SUPERVISOR')";
    private static final String ACTIVE = "('OPEN', 'ASSIGNED', 'IN_PROGRESS')";

    private final NamedParameterJdbcTemplate jdbc;
    private final BusinessCalendar calendar;

    public ReportService(NamedParameterJdbcTemplate jdbc, BusinessCalendar calendar) {
        this.jdbc = jdbc;
        this.calendar = calendar;
    }

    // ---- dashboard ------------------------------------------------------------------------

    /** Missing dates default to the last {@value #DEFAULT_PERIOD_DAYS} days including today. */
    @PreAuthorize(MANAGERS)
    public Summary summary(Long siteId, LocalDate from, LocalDate to) {
        LocalDate today = calendar.today();
        LocalDate periodTo = to == null ? today : to;
        LocalDate periodFrom = from == null ? periodTo.minusDays(DEFAULT_PERIOD_DAYS - 1L) : from;
        requireOrdered(periodFrom, periodTo);

        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("siteId", siteId)
                .addValue("today", today)
                .addValue("upTo", today.plusDays(UPCOMING_DAYS))
                .addValue("fromTs", utc(periodFrom))
                .addValue("toTs", utc(periodTo.plusDays(1)));
        String site = siteId == null ? "" : " AND a.site_id = :siteId";

        Map<String, Long> assetsByStatus = countsBy(
                "SELECT a.status k, COUNT(*) n FROM assets a WHERE 1 = 1" + site + " GROUP BY a.status", p);
        Map<String, Long> ordersByStatus = countsBy("""
                SELECT w.status k, COUNT(*) n FROM work_orders w JOIN assets a ON a.id = w.asset_id
                WHERE 1 = 1""" + site + " GROUP BY w.status", p);
        long overdue = count("""
                SELECT COUNT(*) FROM work_orders w JOIN assets a ON a.id = w.asset_id
                WHERE w.status IN""" + ACTIVE + " AND w.due_date < :today" + site, p);
        long created = count("""
                SELECT COUNT(*) FROM work_orders w JOIN assets a ON a.id = w.asset_id
                WHERE w.created_at >= :fromTs AND w.created_at < :toTs""" + site, p);
        long completed = count("""
                SELECT COUNT(*) FROM work_orders w JOIN assets a ON a.id = w.asset_id
                WHERE w.completed_at >= :fromTs AND w.completed_at < :toTs""" + site, p);
        long upcoming = count("""
                SELECT COUNT(*) FROM maintenance_plans m JOIN assets a ON a.id = m.asset_id
                WHERE m.active = TRUE AND m.next_due_date <= :upTo""" + site, p);
        long failed = count("""
                SELECT COUNT(*) FROM inspections i JOIN assets a ON a.id = i.asset_id
                WHERE i.outcome = 'FAIL' AND i.inspected_at >= :fromTs AND i.inspected_at < :toTs""" + site, p);
        long awaitingCorrection = count("""
                SELECT COUNT(*) FROM inspections i JOIN assets a ON a.id = i.asset_id
                WHERE i.outcome = 'FAIL' AND i.corrective_order_id IS NULL""" + site, p);

        long open = ordersByStatus.getOrDefault("OPEN", 0L);
        long assigned = ordersByStatus.getOrDefault("ASSIGNED", 0L);
        long inProgress = ordersByStatus.getOrDefault("IN_PROGRESS", 0L);
        return new Summary(today, siteId, periodFrom, periodTo, UPCOMING_DAYS,
                assetsByStatus.getOrDefault("ACTIVE", 0L), assetsByStatus.getOrDefault("OUT_OF_SERVICE", 0L),
                open, assigned, inProgress, open + assigned + inProgress, overdue,
                ordersByStatus.getOrDefault("COMPLETED", 0L), created, completed, upcoming, failed,
                awaitingCorrection);
    }

    /**
     * Orders created and completed per business date, for the dashboard chart and the API. Same
     * defaults, filters and period predicates as {@link #summary}, so the totals always agree with it.
     * Timestamps are bucketed in Java with the business time zone rather than with SQL
     * {@code CONVERT_TZ}, which needs MySQL's time zone tables and would be wrong across DST changes
     * in other zones. A period is at most {@value #MAX_TREND_DAYS} days, which also bounds the rows read.
     */
    @PreAuthorize(MANAGERS)
    public Trend dailyTrend(Long siteId, LocalDate from, LocalDate to) {
        LocalDate periodTo = to == null ? calendar.today() : to;
        LocalDate periodFrom = from == null ? periodTo.minusDays(DEFAULT_PERIOD_DAYS - 1L) : from;
        requireOrdered(periodFrom, periodTo);
        long length = ChronoUnit.DAYS.between(periodFrom, periodTo) + 1;
        if (length > MAX_TREND_DAYS) {
            throw new BusinessRuleException("from", "the trend covers at most " + MAX_TREND_DAYS + " days");
        }

        long[] created = new long[(int) length];
        long[] completed = new long[(int) length];
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("siteId", siteId)
                .addValue("fromTs", utc(periodFrom))
                .addValue("toTs", utc(periodTo.plusDays(1)));
        String site = siteId == null ? "" : " AND a.site_id = :siteId";
        ZoneId zone = calendar.zone();
        jdbc.query("""
                SELECT 'C' k, w.created_at t FROM work_orders w JOIN assets a ON a.id = w.asset_id
                WHERE w.created_at >= :fromTs AND w.created_at < :toTs""" + site + """

                UNION ALL
                SELECT 'D' k, w.completed_at t FROM work_orders w JOIN assets a ON a.id = w.asset_id
                WHERE w.completed_at >= :fromTs AND w.completed_at < :toTs""" + site, p, (ResultSet rs) -> {
            LocalDate date = rs.getObject("t", LocalDateTime.class).toInstant(ZoneOffset.UTC).atZone(zone)
                    .toLocalDate();
            int day = (int) ChronoUnit.DAYS.between(periodFrom, date);
            if ("C".equals(rs.getString("k"))) {
                created[day]++;
            } else {
                completed[day]++;
            }
        });

        List<DailyCount> days = new ArrayList<>(created.length);
        for (int i = 0; i < created.length; i++) {
            days.add(new DailyCount(periodFrom.plusDays(i), created[i], completed[i]));
        }
        return new Trend(siteId, periodFrom, periodTo, List.copyOf(days));
    }

    /** The caller's own work; technicians see only these figures. */
    @PreAuthorize("isAuthenticated() and #userId == principal.id")
    public TechnicianSummary technicianSummary(long userId) {
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("userId", userId)
                .addValue("today", calendar.today());
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(w.status = 'ASSIGNED'), 0) assigned,
                       COALESCE(SUM(w.status = 'IN_PROGRESS'), 0) in_progress,
                       COALESCE(SUM(w.status IN""" + ACTIVE + """
                 AND w.due_date < :today), 0) overdue,
                       COALESCE(SUM(w.status = 'COMPLETED'), 0) awaiting
                FROM work_orders w WHERE w.assignee_id = :userId""", p,
                (rs, i) -> new TechnicianSummary(rs.getLong("assigned"), rs.getLong("in_progress"),
                        rs.getLong("overdue"), rs.getLong("awaiting")));
    }

    // ---- work order report ----------------------------------------------------------------

    @PreAuthorize(MANAGERS)
    public long countRows(ReportFilter filter) {
        Query q = reportQuery(filter);
        return count("SELECT COUNT(*) " + q.fromWhere(), q.params());
    }

    @PreAuthorize(MANAGERS)
    public List<ReportRow> preview(ReportFilter filter, int limit) {
        Query q = reportQuery(filter);
        LocalDate today = calendar.today();
        return jdbc.query(q.select() + " LIMIT " + Math.min(limit, 500), q.params(),
                (rs, i) -> row(rs, today));
    }

    /** Streams rows (up to {@value #MAX_EXPORT_ROWS}) to the consumer, in report order. */
    @PreAuthorize(MANAGERS)
    public void export(ReportFilter filter, Consumer<ReportRow> sink) {
        Query q = reportQuery(filter);
        LocalDate today = calendar.today();
        jdbc.query(q.select() + " LIMIT " + MAX_EXPORT_ROWS, q.params(),
                (ResultSet rs) -> sink.accept(row(rs, today)));
    }

    private record Query(String fromWhere, MapSqlParameterSource params) {

        String select() {
            return """
                    SELECT w.id, a.asset_code, a.name asset_name, s.code site_code, w.type, w.priority, w.status,
                           w.due_date, u.display_name assignee, w.description, w.created_at, w.completed_at,
                           w.completion_notes, w.verified_at, v.display_name verifier
                    """ + fromWhere + " ORDER BY w.due_date, w.id";
        }
    }

    private Query reportQuery(ReportFilter f) {
        requireOrdered(f.from(), f.to());
        MapSqlParameterSource p = new MapSqlParameterSource();
        StringBuilder sql = new StringBuilder("""
                FROM work_orders w
                JOIN assets a ON a.id = w.asset_id
                JOIN sites s ON s.id = a.site_id
                LEFT JOIN users u ON u.id = w.assignee_id
                LEFT JOIN users v ON v.id = w.verified_by
                WHERE 1 = 1""");
        if (f.status() != null) {
            sql.append(" AND w.status = :status");
            p.addValue("status", f.status().name());
        }
        if (f.siteId() != null) {
            sql.append(" AND a.site_id = :siteId");
            p.addValue("siteId", f.siteId());
        }
        DateField field = f.effectiveDateField();
        if (f.from() != null) {
            sql.append(" AND ").append(field.column()).append(" >= :from");
            p.addValue("from", field.isTimestamp() ? utc(f.from()) : f.from());
        }
        if (f.to() != null) {
            if (field.isTimestamp()) {
                sql.append(" AND ").append(field.column()).append(" < :to");
                p.addValue("to", utc(f.to().plusDays(1)));
            } else {
                sql.append(" AND ").append(field.column()).append(" <= :to");
                p.addValue("to", f.to());
            }
        }
        return new Query(sql.toString(), p);
    }

    private static ReportRow row(ResultSet rs, LocalDate today) throws SQLException {
        WorkOrderStatus status = WorkOrderStatus.valueOf(rs.getString("status"));
        LocalDate due = rs.getObject("due_date", LocalDate.class);
        return new ReportRow(rs.getLong("id"), rs.getString("asset_code"), rs.getString("asset_name"),
                rs.getString("site_code"), WorkOrderType.valueOf(rs.getString("type")),
                Priority.valueOf(rs.getString("priority")), status, status.isActive() && due.isBefore(today), due,
                rs.getString("assignee"), rs.getString("description"), instant(rs, "created_at"),
                instant(rs, "completed_at"), rs.getString("completion_notes"), instant(rs, "verified_at"),
                rs.getString("verifier"));
    }

    // ---- helpers --------------------------------------------------------------------------

    private static void requireOrdered(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessRuleException("to", "must not be before from");
        }
    }

    /** Start of a business date, as the UTC wall-clock value stored in DATETIME columns. */
    private LocalDateTime utc(LocalDate businessDate) {
        return LocalDateTime.ofInstant(businessDate.atStartOfDay(calendar.zone()).toInstant(), ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private long count(String sql, MapSqlParameterSource p) {
        Long n = jdbc.queryForObject(sql, p, Long.class);
        return n == null ? 0 : n;
    }

    private Map<String, Long> countsBy(String sql, MapSqlParameterSource p) {
        Map<String, Long> result = new HashMap<>();
        jdbc.query(sql, p, (ResultSet rs) -> {
            result.put(rs.getString("k"), rs.getLong("n"));
        });
        return result;
    }
}
