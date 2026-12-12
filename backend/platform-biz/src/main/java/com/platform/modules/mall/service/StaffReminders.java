package com.platform.modules.mall.service;

import com.platform.modules.sys.service.OrgActionScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 员工在业务原列表维护本人提醒, 复用工作台的阶段、工位及修订定义. */
@Service
@RequiredArgsConstructor
public class StaffReminders {
    private static final Map<String, List<String>> GROUPS = Map.of(
            "custom", List.of("CUSTOM", "CUSTOM_REVIEW"),
            "contacts", List.of("CONTACT"),
            "work", List.of("WORK_REVIEW", "WORK_MAKING", "WORK_QUALITY"),
            "shipping", List.of("SHIPMENT"),
            "refunds", List.of("REFUND_REVIEW", "REFUND_EXECUTE", "REFUND_RETRY", "REFUND_ATTENTION"),
            "support", List.of("REFUND_SUPPORT"),
            "care", List.of("CARE_PROCESS", "CARE_DISPATCH"),
            "community", List.of("COMMUNITY"),
            "stock", List.of("STOCK"),
            "feedback", List.of("FEEDBACK"));

    /** 在此岗位授权范围查询固定待办阶段. */
    public record Access(String kind, OrgActionScope scope) {}
    /** 修订以字符串传给浏览器, 避免 JavaScript 舍入. */
    public record Target(long id, long revision) {}
    /** 一个业务行可有多个实际阶段, 页面以业务行聚合. */
    public record Selection(String kind, long id, long revision) {}
    /** 分页信息供业务列表复用. */
    public record Queue(List<Map<String, Object>> rows, long total) {}

    private final JdbcTemplate jdbc;

    /** 只允许内部固定的请求表别名, 过期的当前设计需重新报价, 已转购买需求的由联系岗位继续处理. */
    public static String needsQuote(String alias) {
        if (!Set.of("r", "t").contains(alias)) throw new IllegalArgumentException("无效申请表别名");
        return """
                (@.status IN ('SUBMITTED','DECLINED') OR (@.status IN ('QUOTED','ACCEPTED')
                  AND EXISTS (SELECT 1 FROM CC_CUSTOM_FORMAL_QUOTE expiring
                    WHERE expiring.request_id=@.id AND expiring.version=@.quote_version
                    AND expiring.design_revision=@.design_revision AND expiring.expires_at<=NOW())
                  AND NOT EXISTS (SELECT 1 FROM CC_PURCHASE_INTENT active_intent
                    WHERE active_intent.user_id=@.user_id AND active_intent.active_design_id=@.snapshot_id
                    AND active_intent.scope_org_no=@.scope_org_no)))
                """.replace("@", alias);
    }

    private static final Map<String, Task> EXISTING = Map.of(
            "CUSTOM", Task.original("CC_CUSTOM_REQUEST", "revision", needsQuote("t"),
                    "custom:request:list", "custom:request:quote"),
            "CUSTOM_REVIEW", Task.original("CC_CUSTOM_REQUEST", "revision", "t.status='SUBMITTED'",
                    "custom:request:list", "custom:request:review"),
            "COMMUNITY", Task.original("CC_COMMUNITY_POST", "version", "t.status='PENDING'",
                    "community:post:list", "community:post:moderate"),
            "CONTACT", Task.original("CC_PURCHASE_INTENT", "revision", "t.status IN ('PENDING','CONTACTED')",
                    "mall:order:list", "mall:order:info", "mall:order:save"),
            "CARE_PROCESS", Task.original("CC_AFTER_CARE", "revision", "t.status IN ('NEW','IN_TRANSIT','INSPECTED')",
                    "mall:care:list", "mall:care:process"),
            "CARE_DISPATCH", Task.original("CC_AFTER_CARE", "revision", "t.status='RETURN_READY'",
                    "mall:care:list", "mall:care:ship"),
            "STOCK", Task.original("CC_MATERIAL", "revision", "t.enabled=1 AND t.stock<=t.warn_at",
                    "custom:stock:list", "custom:stock:update"));

    /** 整理受控查询定义, 不接受客户端 SQL 或归属字段. */
    public record Task(String from, String id, String organization, String revision, String label,
            String condition, String... permissions) {
        /** 原有提醒沿用表的持久修订号及工作室字段. */
        static Task original(String table, String revision, String condition, String... permissions) {
            return new Task(table + " t", "t.id", "t.scope_org_no", "t." + revision, "NULL", condition, permissions);
        }
    }

    /** 只从既有类型或共用待办清单取得 SQL 和权限. */
    public static Task task(String kind) {
        Task existing = EXISTING.get(kind);
        if (existing != null) return existing;
        try {
            MerchantTodo task = MerchantTodo.valueOf(kind);
            return new Task(task.from(), task.id(), task.organization(), task.revision(), task.label(),
                    task.condition(), task.permissions());
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("请选择有效的待办类型");
        }
    }

    /** 获取固定路由业务范围, 不接受自定义查询类型. */
    public static List<String> kinds(String group) {
        var result = GROUPS.get(group);
        if (result == null) throw new IllegalArgumentException("请选择有效业务待办");
        return result;
    }

    /** 验证可选的业务列表编号, 仅用于收窄原业务查询. */
    public static List<Long> ids(String value) {
        if (value == null || value.isBlank()) return List.of();
        if (value.length() > 2000) throw new IllegalArgumentException("列表记录过多");
        var result = new java.util.HashSet<Long>();
        for (String part : value.split(",", -1)) {
            if (!part.matches("[1-9][0-9]{0,17}")) throw new IllegalArgumentException("列表记录编号无效");
            result.add(Long.parseLong(part));
        }
        if (result.size() > 100) throw new IllegalArgumentException("每页最多查询 100 条");
        return result.stream().sorted().toList();
    }

    /** JDBC 列表按指定记录编号缩小范围. */
    public static String idFilter(String column, List<Long> ids, List<Object> arguments) {
        if (ids.isEmpty()) return "";
        arguments.addAll(ids);
        return " AND " + column + " IN (" + String.join(",", java.util.Collections.nCopies(ids.size(), "?")) + ")";
    }

    /** 全部页面只标记当前页; 待办及忽略页面按唯一业务编号分页. */
    public Queue queue(List<Access> access, String staff, String mode, int page, int size, List<Long> ids) {
        if (!Set.of("ALL", "PENDING", "IGNORED").contains(mode) || page < 1 || page > 10000
                || size < 1 || size > 100 || ("ALL".equals(mode) && ids.isEmpty())) {
            throw new IllegalArgumentException("请选择有效的提醒列表");
        }
        if (access.isEmpty()) return new Queue(List.of(), 0);
        if ("ALL".equals(mode)) {
            var values = new ArrayList<Object>();
            String sql = candidates(access, staff, ids, 0, values);
            return new Queue(jdbc.queryForList(sql, values.toArray()), 0);
        }
        return page(access, staff, mode, page, size, 0, true);
    }

    /** 两个定制阶段具有相同修订, 历史任一阶段的忽略仍覆盖整条申请. */
    private static String kindPredicate(String kind, String alias, List<Object> values) {
        if ("CUSTOM".equals(storageKind(kind))) return alias + ".kind IN ('CUSTOM','CUSTOM_REVIEW')";
        values.add(kind);
        return alias + ".kind=?";
    }

    /** 双阶段定制忽略统一写入原报价提醒键. */
    private static String storageKind(String kind) {
        return "CUSTOM_REVIEW".equals(kind) ? "CUSTOM" : kind;
    }

    /** 聚合阶段前只读已授权工作室中的有效修订. */
    private static String candidates(List<Access> access, String staff, List<Long> ids, long before, List<Object> values) {
        var statements = new ArrayList<String>();
        for (var permitted : access) {
            Task task = task(permitted.kind());
            values.add(storageKind(permitted.kind()));
            values.add(staff);
            String ignore = kindPredicate(permitted.kind(), "m", values);
            String restriction = permitted.scope().andWhere(task.organization(), values)
                    + idFilter(task.id(), ids, values);
            if (before > 0) {
                restriction += " AND " + task.id() + "<?";
                values.add(before);
            }
            statements.add("SELECT " + task.id() + " AS id,CAST(" + task.revision() + " AS CHAR) AS revision,"
                    + "? AS kind,EXISTS(SELECT 1 FROM CC_STAFF_REMINDER_IGNORE m WHERE m.staff_id=? AND " + ignore
                    + " AND m.target_id=" + task.id() + " AND m.business_revision=" + task.revision() + ") AS ignored"
                    + "," + task.label() + " AS label FROM " + task.from() + " WHERE (" + task.condition() + ")" + restriction);
        }
        return String.join(" UNION ALL ", statements);
    }

    /** 按相同的组合条件分页与计数, 只要仍有一个阶段待办就显示该业务行. */
    private Queue page(List<Access> access, String staff, String mode, int page, int size, long before, boolean count) {
        var values = new ArrayList<Object>();
        String sql = "WITH candidates AS (" + candidates(access, staff, List.of(), before, values) + ") ";
        String predicate = switch (mode) {
            case "IGNORED" -> "MIN(ignored)=1";
            case "RESTORE_ALL" -> "MAX(ignored)=1";
            default -> "MIN(ignored)=0";
        };
        String keys = "SELECT id FROM candidates GROUP BY id HAVING " + predicate;
        long total = count ? jdbc.queryForObject(sql + "SELECT COUNT(*) FROM (" + keys + ") records", Long.class,
                values.toArray()) : 0;
        values.add(size);
        values.add((page - 1) * size);
        var rows = jdbc.queryForList(sql + "SELECT DISTINCT c.id,c.revision,c.kind,c.ignored FROM candidates c"
                + " JOIN (" + keys + " ORDER BY id DESC LIMIT ? OFFSET ?) visible ON visible.id=c.id"
                + " ORDER BY c.id DESC,c.kind", values.toArray());
        return new Queue(rows, total);
    }

    /** 全部忽略或恢复只取业务范围, 按编号继续扫描, 与屏幕当前筛选无关. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int changeQueue(List<Access> access, String staff, boolean ignore, List<Selection> selected) {
        if (access.isEmpty()) return 0;
        if (!selected.isEmpty()) return changeSelected(access, staff, ignore, selected);
        int count = 0;
        long before = 0;
        while (true) {
            Queue result = page(access, staff, ignore ? "PENDING" : "RESTORE_ALL", 1, 100, before, false);
            if (result.rows().isEmpty()) return count;
            var targets = result.rows().stream().filter(row -> flag(row.get("ignored")) != ignore)
                    .map(row -> new Selection((String) row.get("kind"), ((Number) row.get("id")).longValue(),
                            Long.parseLong((String) row.get("revision")))).toList();
            count += changeSelected(access, staff, ignore, targets);
            before = ((Number) result.rows().getLast().get("id")).longValue();
        }
    }

    /** JDBC 的布尔列可能以数字或布尔值返回. */
    private static boolean flag(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number number && number.intValue() != 0;
    }

    /** 按阶段及修订合并操作, 多个权限仅对同一工作室生效. */
    private int changeSelected(List<Access> access, String staff, boolean ignore, List<Selection> selected) {
        int count = 0;
        for (Access permitted : access) {
            String kind = storageKind(permitted.kind());
            List<Target> targets = selected.stream().filter(selection -> kind.equals(selection.kind()))
                    .map(selection -> new Target(selection.id(), selection.revision())).toList();
            count += changeTargets(permitted.kind(), permitted.scope(), staff, ignore, targets);
        }
        return count;
    }

    /** 只修改当前修订的提醒, 忽略或恢复不会改变业务行. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int changeTargets(String kind, OrgActionScope scope, String staff, boolean ignore, List<Target> targets) {
        Task task = task(kind);
        int changed = 0;
        for (Target target : targets.stream().distinct().sorted(java.util.Comparator.comparingLong(Target::id)).toList()) {
            long id = target.id();
            var args = new ArrayList<Object>();
            args.add(id);
            String condition = scope.andWhere(task.organization(), args);
            String source = " FROM " + task.from() + " WHERE " + task.id() + "=? AND ("
                    + task.condition() + ")" + condition;
            // 先锁住当前业务行, 再读取关联日志及退款状态形成的最新修订.
            if (jdbc.queryForList("SELECT " + task.id() + source + " FOR UPDATE",
                    Long.class, args.toArray()).isEmpty()) continue;
            Long revision = jdbc.queryForList("SELECT " + task.revision() + source,
                    Long.class, args.toArray()).stream().findFirst().orElse(null);
            if (revision == null || revision.longValue() != target.revision()) continue;
            var state = new ArrayList<Object>();
            state.add(staff);
            String kindMatch = kindPredicate(kind, "m", state);
            state.add(id);
            state.add(revision);
            Boolean ignored = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM CC_STAFF_REMINDER_IGNORE m"
                    + " WHERE m.staff_id=? AND " + kindMatch + " AND m.target_id=? AND m.business_revision=?)",
                    Boolean.class, state.toArray());
            if (Boolean.TRUE.equals(ignored) == ignore) continue;
            if (ignore) {
                jdbc.update("""
                        INSERT INTO CC_STAFF_REMINDER_IGNORE(staff_id,kind,target_id,business_revision) VALUES(?,?,?,?)
                        ON DUPLICATE KEY UPDATE business_revision=?
                        """, staff, storageKind(kind), id, revision, revision);
            } else {
                var deletion = new ArrayList<Object>();
                deletion.add(staff);
                String kinds = kindPredicate(kind, "m", deletion);
                deletion.add(id);
                deletion.add(revision);
                jdbc.update("DELETE m FROM CC_STAFF_REMINDER_IGNORE m WHERE m.staff_id=? AND " + kinds
                        + " AND m.target_id=? AND m.business_revision=?", deletion.toArray());
            }
            changed++;
        }
        return changed;
    }


    /** 旧单阶段调用继续使用原列表响应. */
    public List<Map<String, Object>> single(Access access, String staff, boolean ignored, int page) {
        var values = new ArrayList<Object>();
        String sql = candidates(List.of(access), staff, List.of(), 0, values);
        values.add((Math.max(1, Math.min(10000, page)) - 1) * 30);
        return jdbc.queryForList("SELECT id,revision,label FROM (" + sql
                + ") task_rows WHERE ignored=" + (ignored ? 1 : 0) + " ORDER BY id DESC LIMIT 30 OFFSET ?",
                values.toArray());
    }
}
