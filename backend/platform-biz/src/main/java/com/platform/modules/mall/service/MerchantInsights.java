package com.platform.modules.mall.service;

import com.platform.modules.sys.service.OrgActionScope;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 基于实付事件和同一客户身份计算真实经营指标, 所有聚合限定岗位数据范围. */
@Service
@RequiredArgsConstructor
public class MerchantInsights {
    private final JdbcTemplate jdbc;

    /** 营收与客户按日统计, 时间边界使用数据库业务时区的自然日. */
    public Map<String, Object> read(int days, OrgActionScope scope) {
        return read(days, false, null, null, scope);
    }

    /** 定制日期包含起止自然日. 期间最多一年, 避免不受控的经营聚合查询. */
    public Map<String, Object> read(
            int days, boolean yesterday, LocalDate from, LocalDate through, OrgActionScope scope) {
        LocalDate today = jdbc.queryForObject("SELECT CURRENT_DATE", Date.class).toLocalDate();
        if ((from == null) != (through == null)
                || (from != null
                        && (from.isAfter(through)
                                || through.isAfter(today)
                                || ChronoUnit.DAYS.between(from, through) >= 366))
                || (from == null && !List.of(1, 7, 30, 90).contains(days))) {
            throw new IllegalArgumentException("请选择有效的统计日期，最多366天且不能晚于今天");
        }
        LocalDate end =
                through != null ? through.plusDays(1) : yesterday ? today : today.plusDays(1);
        LocalDate start = from == null ? end.minusDays(yesterday ? 1 : days) : from;
        var placed = new ArrayList<Object>(List.of(start, end));
        String placedScope = scope.andWhere("o.scope_org_no", placed);
        var ordered =
                jdbc.queryForMap(
                        """
                        SELECT COUNT(*) AS orders, COUNT(DISTINCT NULLIF(o.user_id,0)) AS placedCustomers
                        FROM mall_order o WHERE o.add_time>=? AND o.add_time<? AND COALESCE(o.order_type,'')<>'S'
                        """
                                + placedScope,
                        placed.toArray());
        var actual = new ArrayList<Object>(List.of(start, end));
        String paymentScope = scope.andWhere("o.scope_org_no", actual);
        var revenue =
                jdbc.queryForMap(
                        """
                        SELECT COUNT(*) AS paidOrders,COUNT(DISTINCT NULLIF(o.user_id,0)) AS paidCustomers,
                          COALESCE(SUM(o.actual_price),0) AS paidAmount,
                          COALESCE(SUM(CASE WHEN c.order_id IS NOT NULL THEN o.actual_price ELSE 0 END),0) AS customAmount,
                          COALESCE(SUM(CASE WHEN c.order_id IS NULL THEN o.actual_price ELSE 0 END),0) AS standardAmount
                        FROM mall_order o LEFT JOIN CC_ORDER_CUSTOMIZATION c ON c.order_id=o.id
                        WHERE o.pay_time>=? AND o.pay_time<? AND COALESCE(o.order_type,'')<>'S'
                        """
                                + paymentScope,
                        actual.toArray());
        BigDecimal refunds =
                jdbc.queryForObject(
                        """
                        SELECT COALESCE(SUM(r.amount_fen),0)/100 FROM CC_REFUND r
                        JOIN mall_order o ON o.id=r.order_id
                        WHERE r.status='SUCCEEDED' AND r.update_time>=? AND r.update_time<?
                          AND COALESCE(o.order_type,'')<>'S'
                        """
                                + paymentScope,
                        BigDecimal.class,
                        actual.toArray());
        var amounts = new java.util.LinkedHashMap<>(revenue);
        BigDecimal gross = (BigDecimal) revenue.get("paidAmount");
        long paidOrders = ((Number) revenue.get("paidOrders")).longValue();
        amounts.put("refundAmount", refunds);
        amounts.put("netAmount", gross.subtract(refunds));
        amounts.put(
                "averageOrderAmount",
                paidOrders == 0
                        ? null
                        : gross.divide(BigDecimal.valueOf(paidOrders), 2, RoundingMode.HALF_UP));
        var conversion = new ArrayList<Object>(List.of(start, end));
        String requestScope = scope.andWhere("r.scope_org_no", conversion);
        var customConversion =
                jdbc.queryForMap(
                        """
                        SELECT COUNT(*) AS requested,COUNT(CASE WHEN o.pay_time IS NOT NULL THEN 1 END) AS paid
                        FROM CC_CUSTOM_REQUEST_DESIGN d JOIN CC_CUSTOM_REQUEST r ON r.id=d.request_id
                        LEFT JOIN mall_order o ON o.id=r.order_id AND o.scope_org_no=r.scope_org_no
                        WHERE d.revision=1 AND d.created_at>=? AND d.created_at<?
                        """
                                + requestScope,
                        conversion.toArray());
        var payments =
                jdbc.queryForList(
                        """
                        SELECT DATE(o.pay_time) AS day,COUNT(*) AS paidOrders, SUM(o.actual_price) AS amount,
                          COUNT(DISTINCT NULLIF(o.user_id,0)) AS customers
                        FROM mall_order o WHERE o.pay_time>=? AND o.pay_time<? AND COALESCE(o.order_type,'')<>'S'
                        """
                                + paymentScope
                                + " GROUP BY DATE(o.pay_time) ORDER BY day",
                        actual.toArray());
        var returning =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*) FROM (SELECT o.scope_org_no,o.user_id FROM mall_order o
                        WHERE o.pay_time>=? AND o.pay_time<? AND COALESCE(o.order_type,'')<>'S' AND o.user_id>0
                        """
                                + paymentScope
                                + """
                                  AND EXISTS(SELECT 1 FROM mall_order p WHERE p.scope_org_no=o.scope_org_no
                                     AND p.user_id=o.user_id AND COALESCE(p.order_type,'')<>'S' AND (p.pay_time<o.pay_time OR (p.pay_time=o.pay_time AND p.id<o.id)))
                                GROUP BY o.scope_org_no,o.user_id) again
                                """,
                        Long.class,
                        actual.toArray());
        var profiles = new ArrayList<Object>();
        String customerSet = MerchantCustomers.customerSet(scope, profiles);
        String registrations =
                """
                SELECT c.user_id,MIN(CASE WHEN p.registration_verified=1 THEN p.registered_at END) AS registered_at,
                  MAX(t.id IS NOT NULL) AS member
                FROM (%s) c JOIN WX_USER u ON c.user_id=u.ID
                LEFT JOIN CC_CUSTOMER_PROFILE p ON p.scope_org_no=c.scope_org_no AND p.user_id=c.user_id
                LEFT JOIN CC_CUSTOMER_TIER t ON p.scope_org_no=t.scope_org_no AND p.tier_id=t.id AND t.enabled=1
                WHERE %s GROUP BY c.user_id
                """
                        .formatted(customerSet, MerchantCustomers.MINI_ACCOUNT);
        profiles.add(start);
        profiles.add(end);
        var customers =
                jdbc.queryForMap(
                        """
                        WITH registrations AS (%s)
                        SELECT COUNT(*) AS registered,
                          COUNT(CASE WHEN registered_at IS NULL THEN 1 END) AS historicalRegistrations,
                          COUNT(CASE WHEN registered_at>=? AND registered_at<? THEN 1 END) AS newRegistrations,
                          COUNT(CASE WHEN member=1 THEN 1 END) AS members
                        FROM registrations
                        """
                                .formatted(registrations),
                        profiles.toArray());
        var growth =
                jdbc.queryForList(
                        """
                        WITH registrations AS (%s)
                        SELECT DATE(registered_at) AS day,COUNT(*) AS customers
                        FROM registrations WHERE registered_at>=? AND registered_at<?
                        GROUP BY DATE(registered_at) ORDER BY day
                        """
                                .formatted(registrations),
                        profiles.toArray());
        var activity = new ArrayList<Object>(List.of(start, end));
        String activityScope = scope.andWhere("a.scope_org_no", activity);
        Long active =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(DISTINCT a.user_id)
                        FROM CC_CUSTOMER_ACTIVE_DAY a JOIN WX_USER u ON u.ID=a.user_id
                        WHERE a.activity_day>=? AND a.activity_day<? AND %s
                        """
                                        .formatted(MerchantCustomers.MINI_ACCOUNT)
                                + activityScope,
                        Long.class,
                        activity.toArray());
        var goods =
                jdbc.queryForList(
                        """
                        SELECT l.goods_id AS id,MAX(l.goods_name) AS name,SUM(l.number) AS quantity
                        FROM mall_order_goods l JOIN mall_order o ON o.id=l.order_id
                        WHERE o.pay_time>=? AND o.pay_time<? AND COALESCE(o.order_type,'')<>'S'
                        """
                                + paymentScope
                                + " GROUP BY l.goods_id ORDER BY quantity DESC,l.goods_id LIMIT 5",
                        actual.toArray());
        var materials =
                jdbc.queryForList(
                        """
                        SELECT m.componentType AS type,m.optionCode AS code,MAX(m.label) AS name,SUM(m.instances) AS quantity
                        FROM mall_order o JOIN CC_ORDER_CUSTOMIZATION c ON c.order_id=o.id
                        JOIN CC_DESIGN_SNAPSHOT s ON s.id=c.snapshot_id
                        CROSS JOIN JSON_TABLE(s.price_breakdown_json,'$.components[*]' COLUMNS(
                          componentType VARCHAR(32) PATH '$.componentType', optionCode VARCHAR(64) PATH '$.optionCode',
                          label VARCHAR(120) PATH '$.name', instances INT PATH '$.instances'
                        )) m
                        WHERE o.pay_time>=? AND o.pay_time<? AND COALESCE(o.order_type,'')<>'S' AND m.optionCode IS NOT NULL
                        """
                                + paymentScope
                                + " GROUP BY m.componentType,m.optionCode ORDER BY quantity"
                                + " DESC,m.optionCode LIMIT 5",
                        actual.toArray());
        var recent =
                jdbc.queryForList(
                        """
                        SELECT o.order_sn AS number,o.pay_time AS time,o.actual_price AS amount
                        FROM mall_order o WHERE o.pay_time>=? AND o.pay_time<? AND COALESCE(o.order_type,'')<>'S'
                        """
                                + paymentScope
                                + " ORDER BY o.pay_time DESC,o.id DESC LIMIT 5",
                        actual.toArray());
        return Map.ofEntries(
                Map.entry("start", start),
                Map.entry("end", end.minusDays(1)),
                Map.entry("orders", ordered),
                Map.entry("revenue", amounts),
                Map.entry("customConversion", customConversion),
                Map.entry("payments", payments),
                Map.entry("customers", customers),
                Map.entry("growth", growth),
                Map.entry("returning", returning == null ? 0 : returning),
                Map.entry("active", active == null ? 0 : active),
                Map.entry("visitorState", "UNAVAILABLE"),
                Map.entry("topGoods", goods),
                Map.entry("topMaterials", materials),
                Map.entry("recent", recent));
    }
}
