package com.platform.modules.mall.service;

import com.platform.common.utils.JsonContract;
import com.platform.common.utils.StringUtils;
import com.platform.modules.custom.dto.CustomQuoteRequest;
import com.platform.modules.custom.service.CustomDesignService;
import com.platform.modules.mall.dao.MallOrderGoodsDao;
import com.platform.modules.mall.dao.MallProductDao;
import com.platform.modules.mall.entity.MallOrderEntity;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 独立维修改款工单, 使用原订单证明售后来源并复用商城支付. */
@Service
@RequiredArgsConstructor
public class AfterCareService {
    public static final String SERVICE_ORDER_TYPE = "S";

    private final JdbcTemplate jdbc;
    private final MallOrderService orders;
    private final BusinessOrganization organizations;
    private final LegalDocumentService agreements;
    private final CustomDesignService designs;
    private final MallOrderGoodsDao orderLines;
    private final MallProductDao products;
    private final OrderRefundService refunds;
    private final AfterCareMaterials materials;

    /** 原订单可选, 外店珠宝采用联系客服后登记. */
    public record Intake(
            String kind, Integer orderId, Long customerId, String subject, String problem) {}

    /** 处理动作采用当前版本, 双向物流及实际支出写服务历史. */
    public record Action(
            int revision,
            String step,
            String note,
            Boolean qualityProblem,
            String carrier,
            String tracking,
            BigDecimal freight,
            String bearer,
            Integer exchangeItemId) {
        /** 制作、寄回及质检可以不携带换货订单商品. */
        public Action(
                int revision,
                String step,
                String note,
                Boolean qualityProblem,
                String carrier,
                String tracking,
                BigDecimal freight,
                String bearer) {
            this(revision, step, note, qualityProblem, carrier, tracking, freight, bearer, null);
        }
    }

    /** 报价含材料清单、双向物流责任和制作方案, 顾客确认前不创建费用订单. */
    public record Offer(
            int revision,
            List<AfterCareMaterials.Selection> materials,
            BigDecimal labor,
            BigDecimal inbound,
            BigDecimal outbound,
            String plan) {}

    /** 明确保留旧件选择, 顾客未明确放弃时随成品返还. */
    public record Decision(int revision, boolean accept, boolean waiveOldParts) {}

    /** 起算规则由商家配置, 缺省时仍可受理并核对保修凭证. */
    public record Policy(int days, String basis, int version) {}

    /** 售后流程锁定真实工作室、来源、状态与费用订单. */
    private record Case(
            long id,
            String organization,
            Long customer,
            Integer original,
            Integer bill,
            String kind,
            String state,
            String subject,
            String problem,
            int revision,
            Boolean qualityProblem,
            String offer,
            boolean keepOldParts,
            Timestamp updatedAt,
            Timestamp createdAt) {}

    /** 已登录的顾客可以申请本人订单维修或改款. */
    @Transactional
    public long openCustomer(long customerId, Intake input) {
        if (input.orderId() == null) {
            throw new IllegalArgumentException("非本店首饰请先联系商家登记");
        }
        return newCase(input, customerId, defaultShop());
    }

    /** 人工登记允许无本店订单, 可关联工作室已知的顾客. */
    @Transactional
    public long openStaff(Intake input, String shop, OrgActionScope scope) {
        requireScope(scope, shop);
        if (input.orderId() == null && input.customerId() != null) {
            requireCustomer(input.customerId(), shop);
        }
        return newCase(input, input.customerId(), shop);
    }

    /** 分页获取员工授权范围内或顾客本人的工单, 不读取订单联系方式. */
    public Map<String, Object> list(
            OrgActionScope scope, Long owner, String kind, int page, String todo) {
        return list(scope, owner, kind, page, todo, null, List.of());
    }

    /** 仅在员工打开待办视图时过滤其当前修订已忽略的提醒. */
    public Map<String, Object> list(
            OrgActionScope scope, Long owner, String kind, int page, String todo, String staffId, List<Long> ids) {
        if (page < 1
                || page > 10000
                || kind != null
                        && !Set.of("REPAIR", "RESTYLE", "RETURN", "EXCHANGE").contains(kind)) {
            throw new IllegalArgumentException("售后筛选或页码无效");
        }
        var args = new ArrayList<Object>();
        String where = " WHERE 1=1";
        if (owner != null) {
            where += " AND customer_id=? AND scope_org_no=?";
            args.add(owner);
            args.add(organizations.defaultOrganization());
        } else {
            where += scope.andWhere("scope_org_no", args) + StaffReminders.idFilter("id", ids, args);
        }
        if (kind != null) {
            where += " AND kind=?";
            args.add(kind);
        }
        if ("process".equals(todo)) {
            where += " AND status IN ('NEW','IN_TRANSIT','INSPECTED')";
        } else if ("dispatch".equals(todo)) {
            where += " AND status='RETURN_READY'";
        }
        if (owner == null && staffId != null && ("process".equals(todo) || "dispatch".equals(todo))) {
            where += " AND NOT EXISTS (SELECT 1 FROM CC_STAFF_REMINDER_IGNORE m WHERE m.staff_id=?"
                    + " AND m.kind=? AND m.target_id=CC_AFTER_CARE.id AND m.business_revision=CC_AFTER_CARE.revision)";
            args.add(staffId);
            args.add("dispatch".equals(todo) ? "CARE_DISPATCH" : "CARE_PROCESS");
        }
        Long total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM CC_AFTER_CARE" + where, Long.class, args.toArray());
        args.add((page - 1) * 20);
        var records =
                jdbc
                        .query(
                                "SELECT * FROM CC_AFTER_CARE"
                                        + where
                                        + " ORDER BY id DESC LIMIT 20 OFFSET ?",
                                (row, index) -> map(row),
                                args.toArray())
                        .stream()
                        .map(this::summary)
                        .toList();
        return Map.of("records", records, "total", total == null ? 0 : total);
    }

    /** 返回可核对的服务历史及本次费用订单状态. */
    public Map<String, Object> detail(long id, OrgActionScope scope, Long customerId) {
        Case care = find(id, false);
        checkAccess(care, scope, customerId);
        var response = new LinkedHashMap<>(summary(care));
        response.put("offer", care.offer() == null ? null : JsonContract.object(care.offer()));
        response.put("keepOldParts", care.keepOldParts());
        response.put("warranty", warranty(care));
        response.put(
                "photos",
                jdbc.queryForList(
                        "SELECT id FROM CC_AFTER_CARE_PHOTO WHERE care_id=? ORDER BY id",
                        Long.class,
                        id));
        response.put(
                "events",
                jdbc.query(
                        """
                        SELECT action,details_json,created_at,revision FROM CC_AFTER_CARE_EVENT
                        WHERE care_id=? ORDER BY revision DESC LIMIT 100
                        """,
                        (row, index) ->
                                Map.of(
                                        "action",
                                        row.getString("action"),
                                        "details",
                                        JsonContract.object(row.getString("details_json")),
                                        "time",
                                        row.getTimestamp("created_at"),
                                        "revision",
                                        row.getInt("revision")),
                        id));
        response.put(
                "canCopyDesign", "RESTYLE".equals(care.kind()) && originalDesign(care) != null);
        if ("EXCHANGE".equals(care.kind())
                && care.original() != null
                && "INSPECTED".equals(care.state())) {
            response.put(
                    "exchangeLines",
                    jdbc.queryForList(
                            """
                            SELECT id,goods_name AS name,number FROM mall_order_goods
                            WHERE order_id=? ORDER BY id
                            """,
                            care.original()));
        }
        if ("RETURN".equals(care.kind()) && "REFUND_PENDING".equals(care.state())) {
            response.put(
                    "refundState",
                    jdbc
                            .queryForList(
                                    "SELECT status FROM CC_REFUND WHERE order_id=?",
                                    String.class,
                                    care.original())
                            .stream()
                            .findFirst()
                            .orElse("PENDING_REVIEW"));
        }
        var bill = care.bill() == null ? null : orders.getById(care.bill());
        response.put(
                "bill",
                bill == null
                        ? null
                        : Map.of(
                                "id",
                                bill.getId(),
                                "amount",
                                bill.getActualPrice(),
                                "payStatus",
                                bill.getPayStatus(),
                                "status",
                                bill.getOrderStatus()));
        return response;
    }

    /** 从本人的历史成交快照复制为新草稿, 之后继续使用已有三维编辑器. */
    @Transactional
    public Map<String, Object> copyDesign(long id, long customer) {
        Case care = find(id, false);
        checkAccess(care, null, customer);
        String frozen = originalDesign(care);
        if (!"RESTYLE".equals(care.kind()) || frozen == null) {
            throw new IllegalArgumentException("此服务没有可复制的原定制设计");
        }
        var form = JsonContract.read(frozen, CustomQuoteRequest.class);
        form.setDraftId(null);
        form.setVersion(null);
        var result = new LinkedHashMap<>(designs.saveDraft(customer, form));
        result.put("goodsId", form.getGoodsId());
        return result;
    }

    /** 顾客登记寄回物流或确认收回已完成的珠宝. */
    @Transactional
    public void customerAction(long id, long customer, Action input) {
        Case care = find(id, true);
        checkAccess(care, null, customer);
        revision(care, input.revision());
        switch (input.step()) {
            case "SHIP_IN" -> {
                need(care, "AWAIT_RETURN");
                transition(care, "IN_TRANSIT", "SHIP_IN", logistics(input, null));
            }
            case "CONFIRM_RECEIPT" -> {
                need(care, "SENT");
                transition(care, "COMPLETED", "CONFIRM_RECEIPT", Map.of());
            }
            default -> throw new IllegalArgumentException("该操作需要商家处理");
        }
    }

    /** 商家只沿允许的维修流程操作; 费用以支付结果为准, 不接受手工标记已付. */
    @Transactional
    public void staffAction(
            long id, Action input, OrgActionScope scope, boolean inspection, String operator) {
        Case care = find(id, true);
        checkAccess(care, scope, null);
        revision(care, input.revision());
        if (input.step() == null || inspection != Set.of("PASS", "REWORK").contains(input.step())) {
            throw new IllegalArgumentException("请使用对应的客服或质检入口");
        }
        switch (input.step()) {
            case "APPROVE" -> {
                need(care, "NEW");
                transition(care, "AWAIT_RETURN", input.step(), note(input));
            }
            case "RECEIVE" -> {
                need(care, "AWAIT_RETURN", "IN_TRANSIT");
                if (input.qualityProblem() == null) {
                    throw new IllegalArgumentException("请记录验收结论及质量问题性质");
                }
                jdbc.update(
                        "UPDATE CC_AFTER_CARE SET quality_problem=? WHERE id=?",
                        input.qualityProblem(),
                        id);
                var details = new LinkedHashMap<>(logistics(input, input.qualityProblem()));
                details.put("qualityProblem", input.qualityProblem());
                transition(care, "INSPECTED", input.step(), details);
            }
            case "START" -> {
                need(care, "READY", "WAIT_PAYMENT");
                var details = note(input);
                if (care.bill() != null) {
                    var bill = orders.lockById(care.bill());
                    if (bill == null || !Integer.valueOf(2).equals(bill.getPayStatus())) {
                        throw new IllegalArgumentException("独立服务费用尚未支付确认");
                    }
                }
                materials.consume(
                        id, care.organization(), JsonContract.object(care.offer()), operator);
                transition(care, "WORKING", input.step(), details);
            }
            case "SUBMIT_QUALITY" -> {
                need(care, "WORKING");
                transition(care, "QUALITY", input.step(), note(input));
            }
            case "PASS", "REWORK" -> {
                need(care, "QUALITY");
                transition(
                        care,
                        "PASS".equals(input.step()) ? "RETURN_READY" : "WORKING",
                        input.step(),
                        note(input));
            }
            case "REGISTER_RETURN" -> registerReturn(care, input);
            case "RESERVE_EXCHANGE" -> reserveExchange(care, input);
            default -> throw new IllegalArgumentException("售后动作无效");
        }
    }

    /** 售后寄出有独立履约权限, 处理、报价或质检岗位不能代替发货. */
    @Transactional
    public void dispatch(long id, Action input, OrgActionScope scope) {
        Case care = find(id, true);
        checkAccess(care, scope, null);
        revision(care, input.revision());
        need(care, "RETURN_READY");
        if ("EXCHANGE".equals(care.kind())) {
            var original = orders.lockById(care.original());
            if (original == null
                    || !care.organization().equals(original.getScopeOrgNo())
                    || !Integer.valueOf(2).equals(original.getPayStatus())) {
                throw new IllegalArgumentException("原订单状态已变更, 请核对换货单");
            }
        }
        var details = new LinkedHashMap<>(logistics(input, care.qualityProblem()));
        details.put("keepOldParts", care.keepOldParts());
        transition(care, "SENT", "SHIP_OUT", details);
    }

    /** 验收退回实物后只登记原订单退款, 资金审批及额度仍由现有渠道控制. */
    private void registerReturn(Case care, Action input) {
        need(care, "INSPECTED");
        if (!"RETURN".equals(care.kind()) || care.original() == null) {
            throw new IllegalArgumentException("当前记录不是本店退货");
        }
        var original = orders.lockById(care.original());
        if (original == null
                || !care.organization().equals(original.getScopeOrgNo())
                || !care.customer().equals(original.getUserId())) {
            throw new IllegalArgumentException("原订单已不在当前工作室范围");
        }
        refunds.request(care.original(), care.customer(), required(input.note(), 200, "退货验收说明"));
        transition(care, "REFUND_PENDING", input.step(), note(input));
    }

    /** 验收后按原订单同款扣减一件库存, 旧件不自动入库. */
    private void reserveExchange(Case care, Action input) {
        need(care, "INSPECTED");
        if (!"EXCHANGE".equals(care.kind())
                || care.original() == null
                || input.exchangeItemId() == null) {
            throw new IllegalArgumentException("请选择原订单中的实际换货商品");
        }
        var original = orders.lockById(care.original());
        var item = orderLines.selectById(input.exchangeItemId());
        if (original == null
                || !care.organization().equals(original.getScopeOrgNo())
                || !Integer.valueOf(2).equals(original.getPayStatus())
                || item == null
                || !item.getOrderId().equals(care.original())) {
            throw new IllegalArgumentException("换货商品不属于当前有效订单");
        }
        long previous =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*) FROM CC_AFTER_CARE c JOIN CC_AFTER_CARE_EVENT e ON e.care_id=c.id
                        WHERE c.original_order_id=? AND c.kind='EXCHANGE' AND c.status<>'EXCHANGE_CANCELLED'
                          AND e.action='RESERVE_EXCHANGE'
                          AND JSON_EXTRACT(e.details_json,'$.orderItemId')=?
                        """,
                        Long.class,
                        care.original(),
                        item.getId());
        if (previous >= item.getNumber() || products.deductStock(item.getProductId(), 1) != 1) {
            throw new IllegalArgumentException("已达到该商品可换数量, 或同款库存不足");
        }
        var details = new LinkedHashMap<>(note(input));
        details.put("orderItemId", item.getId());
        details.put("productId", item.getProductId());
        details.put("goodsName", item.getGoodsName());
        transition(care, "RETURN_READY", input.step(), details);
    }

    /** 尚未寄出的换货可作废并回补一次库存, 保留原实物验收记录. */
    @Transactional
    public void cancelExchange(long id, Action input, OrgActionScope scope) {
        Case care = find(id, true);
        checkAccess(care, scope, null);
        revision(care, input.revision());
        need(care, "RETURN_READY");
        if (!"EXCHANGE".equals(care.kind())) {
            throw new IllegalArgumentException("只有尚未寄出的换货单可以作废");
        }
        var order = orders.lockById(care.original());
        if (order == null || !care.organization().equals(order.getScopeOrgNo())) {
            throw new IllegalArgumentException("原订单不属于本工作室");
        }
        var entry =
                jdbc.queryForObject(
                        """
                        SELECT details_json FROM CC_AFTER_CARE_EVENT
                        WHERE care_id=? AND action='RESERVE_EXCHANGE' ORDER BY revision DESC LIMIT 1
                        """,
                        String.class,
                        id);
        int productId = JsonContract.object(entry).path("productId").asInt();
        if (productId <= 0 || products.restoreStock(productId, 1) != 1) {
            throw new IllegalStateException("换货库存回补失败, 本次操作回滚");
        }
        transition(care, "EXCHANGE_CANCELLED", "CANCEL_EXCHANGE", note(input));
    }

    /** 普通报价员工只可搜索具体售后单归属工作室的启用现货目录. */
    public List<AfterCareMaterials.Choice> materialChoices(
            long id, String search, OrgActionScope scope) {
        Case care = find(id, false);
        checkAccess(care, scope, null);
        need(care, "INSPECTED", "QUOTED");
        requireQuotable(care);
        return materials.choices(care.organization(), search);
    }

    /** 报价校验实际材料、计费精度及保修责任, 保存每次公开版本. */
    @Transactional
    public void quote(long id, Offer input, OrgActionScope scope) {
        Case care = find(id, true);
        checkAccess(care, scope, null);
        revision(care, input.revision());
        need(care, "INSPECTED", "QUOTED");
        requireQuotable(care);
        var frozen = materials.freeze(care.organization(), input.materials());
        BigDecimal materialTotal = BigDecimal.ZERO;
        for (var material : frozen) {
            materialTotal =
                    materialTotal.add(
                            money(material.unitPrice())
                                    .multiply(BigDecimal.valueOf(material.quantity())));
        }
        BigDecimal labor = money(input.labor());
        BigDecimal in = money(input.inbound());
        BigDecimal out = money(input.outbound());
        BigDecimal amount = money(materialTotal.add(labor).add(in).add(out));
        if (Boolean.TRUE.equals(care.qualityProblem()) && amount.signum() != 0) {
            throw new IllegalArgumentException("质量问题的必要服务及往返运费由商家承担");
        }
        if ("REPAIR".equals(care.kind())
                && "COVERED".equals(warranty(care))
                && labor.signum() != 0) {
            throw new IllegalArgumentException("保修期内免费维修, 人工费应为零");
        }
        var published =
                Map.of(
                        "materials",
                        frozen,
                        "materialTotal",
                        materialTotal,
                        "labor",
                        labor,
                        "inbound",
                        in,
                        "outbound",
                        out,
                        "total",
                        amount,
                        "plan",
                        required(input.plan(), 1500, "处理方案"),
                        "version",
                        care.revision() + 1,
                        "warranty",
                        warranty(care));
        jdbc.update(
                "UPDATE CC_AFTER_CARE SET offer_json=? WHERE id=?",
                JsonContract.write(published),
                id);
        transition(care, "QUOTED", "QUOTE", published);
    }

    /** 实物退换货流程与维修改款报价分别处理. */
    private void requireQuotable(Case care) {
        if (!Set.of("REPAIR", "RESTYLE").contains(care.kind())) {
            throw new IllegalArgumentException("退货或同款换货不收取维修改款费用");
        }
        if (care.customer() == null) {
            throw new IllegalArgumentException("请先关联由本工作室确认的顾客账号");
        }
    }

    /** 确认冻结方案后, 向本人生成且只生成一笔独立售后费用订单. */
    @Transactional
    public void decide(long id, long customer, Decision input) {
        Case care = find(id, true);
        checkAccess(care, null, customer);
        if (input.accept()
                && List.of("READY", "WAIT_PAYMENT").contains(care.state())
                && care.revision() == input.revision() + 1) {
            return;
        }
        revision(care, input.revision());
        need(care, "QUOTED");
        if (!input.accept()) {
            transition(care, "INSPECTED", "DECLINE", Map.of());
            return;
        }
        var accepted = JsonContract.object(care.offer());
        materials.requireAvailable(care.organization(), accepted);
        BigDecimal amount = money(accepted.path("total").decimalValue());
        Integer bill = amount.signum() == 0 ? null : createFeeOrder(care, customer, amount);
        jdbc.update(
                "UPDATE CC_AFTER_CARE SET service_order_id=?,keep_old_parts=? WHERE id=?",
                bill,
                !input.waiveOldParts(),
                id);
        transition(
                care,
                bill == null ? "READY" : "WAIT_PAYMENT",
                "ACCEPT",
                Map.of(
                        "keepOldParts",
                        !input.waiveOldParts(),
                        "total",
                        amount,
                        "billId",
                        bill == null ? 0 : bill));
    }

    /** 保留旧费用记录, 只在渠道已关闭的费用订单上重新生成同价凭据. */
    @Transactional
    public void renewFee(long id, long customer, int version) {
        Case care = find(id, true);
        checkAccess(care, null, customer);
        revision(care, version);
        need(care, "WAIT_PAYMENT");
        var old = care.bill() == null ? null : orders.lockById(care.bill());
        if (old == null
                || !Integer.valueOf(101).equals(old.getOrderStatus())
                || !Integer.valueOf(0).equals(old.getPayStatus())) {
            throw new IllegalArgumentException("费用订单仍有效或已支付, 请刷新状态");
        }
        int bill = createFeeOrder(care, customer, old.getActualPrice());
        jdbc.update("UPDATE CC_AFTER_CARE SET service_order_id=? WHERE id=?", bill, id);
        transition(
                care,
                "WAIT_PAYMENT",
                "RENEW_FEE",
                Map.of("billId", bill, "previousBillId", old.getId()));
    }

    /** 过程实拍照片在私有库中保存, 读取时继续核对该售后单的权限. */
    @Transactional
    public void addPhoto(long id, OrgActionScope scope, byte[] bytes) {
        Case care = find(id, true);
        checkAccess(care, scope, null);
        need(
                care,
                "INSPECTED",
                "QUOTED",
                "READY",
                "WAIT_PAYMENT",
                "WORKING",
                "QUALITY",
                "RETURN_READY");
        long count =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM CC_AFTER_CARE_PHOTO WHERE care_id=?", Long.class, id);
        if (bytes.length > 2 * 1024 * 1024 || count >= 8) {
            throw new IllegalArgumentException("最多保留 8 张照片, 单张转换后不得超过 2 MB");
        }
        jdbc.update("INSERT INTO CC_AFTER_CARE_PHOTO(care_id,content) VALUES (?,?)", id, bytes);
    }

    /** 未登录或不可办理的账号无法通过编号查看原始实拍文件. */
    public byte[] photo(long id, long photo, OrgActionScope scope, Long customer) {
        checkAccess(find(id, false), scope, customer);
        return jdbc
                .queryForList(
                        "SELECT content FROM CC_AFTER_CARE_PHOTO WHERE care_id=? AND id=?",
                        byte[].class,
                        id,
                        photo)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("照片不存在"));
    }

    /** 报价未发布前, 把人工登记工单关联到经核实的工作室客户. */
    @Transactional
    public void linkCustomer(long id, long customer, int revision, OrgActionScope scope) {
        Case care = find(id, true);
        checkAccess(care, scope, null);
        revision(care, revision);
        need(care, "NEW", "AWAIT_RETURN", "IN_TRANSIT", "INSPECTED");
        if (care.customer() != null || care.original() != null) {
            throw new IllegalArgumentException("已绑定的原订单或顾客不能更换");
        }
        requireCustomer(customer, care.organization());
        jdbc.update("UPDATE CC_AFTER_CARE SET customer_id=? WHERE id=?", customer, id);
        transition(care, care.state(), "LINK_CUSTOMER", Map.of());
    }

    /** 默认保修期一年, 起算方式留空直至商家形成规则. */
    public Policy readPolicy(String shop, OrgActionScope scope) {
        requireScope(scope, shop);
        return jdbc
                .query(
                        "SELECT warranty_days,start_basis,version FROM CC_AFTER_CARE_POLICY WHERE"
                                + " scope_org_no=?",
                        (row, index) -> new Policy(row.getInt(1), row.getString(2), row.getInt(3)),
                        shop)
                .stream()
                .findFirst()
                .orElse(new Policy(365, null, 0));
    }

    /** 保修配置使用当前版本, 编辑不会改写历史报价. */
    @Transactional
    public void savePolicy(String shop, OrgActionScope scope, Policy config) {
        requireScope(scope, shop);
        if (config.days() < 0
                || config.days() > 3650
                || config.basis() != null
                        && !Set.of("PAYMENT", "RECEIPT").contains(config.basis())) {
            throw new IllegalArgumentException("保修时长或起算规则无效");
        }
        int changed =
                config.version() == 0
                        ? jdbc.update(
                                """
                                INSERT IGNORE INTO CC_AFTER_CARE_POLICY(scope_org_no,warranty_days,start_basis,version)
                                VALUES (?,?,?,1)
                                """,
                                shop,
                                config.days(),
                                config.basis())
                        : jdbc.update(
                                """
                                UPDATE CC_AFTER_CARE_POLICY SET warranty_days=?,start_basis=?,version=version+1
                                WHERE scope_org_no=? AND version=?
                                """,
                                config.days(),
                                config.basis(),
                                shop,
                                config.version());
        if (changed != 1) {
            throw new IllegalArgumentException("保修规则已更新, 请刷新后重试");
        }
        jdbc.update(
                """
                INSERT INTO CC_BUSINESS_SETTING_HISTORY(scope_org_no,setting_key,revision,content_json)
                VALUES (?,'WARRANTY',?,?)
                """,
                shop,
                config.version() + 1,
                JsonContract.write(config));
    }

    /** 独立售后交易使用同一支付通道, 无商品SKU或模拟库存. */
    private int createFeeOrder(Case care, long user, BigDecimal amount) {
        agreements.requireAccepted(user);
        var bill = new MallOrderEntity();
        bill.setOrderSn(StringUtils.generateOrderNumber());
        bill.setUserId(user);
        bill.setOrderStatus(0);
        bill.setPayStatus(0);
        bill.setShippingStatus(0);
        bill.setCouponId(0);
        bill.setAddTime(new java.util.Date());
        bill.setOrderType(SERVICE_ORDER_TYPE);
        bill.setParentId(care.original() == null ? 0 : care.original());
        bill.setActualPrice(amount);
        bill.setOrderPrice(amount);
        bill.setGoodsPrice(BigDecimal.ZERO);
        bill.setScopeOrgNo(care.organization());
        if (!orders.save(bill) || bill.getId() == null) {
            throw new IllegalStateException("独立服务费用订单创建失败");
        }
        agreements.freezeForOrder(bill.getId(), user);
        return bill.getId();
    }

    /** 创建服务请求时仅记录真实修理对象, 可使用来自已付款原订单的顾客. */
    private long newCase(Intake input, Long customer, String shop) {
        if (input.kind() == null
                || !Set.of("REPAIR", "RESTYLE", "RETURN", "EXCHANGE").contains(input.kind())) {
            throw new IllegalArgumentException("服务类型无效");
        }
        boolean standardReturn = Set.of("RETURN", "EXCHANGE").contains(input.kind());
        if (standardReturn && input.orderId() == null) {
            throw new IllegalArgumentException("退货或同款换货必须关联本店原订单");
        }
        if (input.orderId() != null) {
            var order = orders.getById(input.orderId());
            if (order == null
                    || !shop.equals(order.getScopeOrgNo())
                    || SERVICE_ORDER_TYPE.equals(order.getOrderType())
                    || customer != null && !customer.equals(order.getUserId())
                    || !Integer.valueOf(2).equals(order.getPayStatus())
                    || !Set.of(300, 301).contains(order.getOrderStatus())) {
                throw new IllegalArgumentException("仅支持本工作室已发货且付款的本人订单");
            }
            if (standardReturn
                    && Boolean.TRUE.equals(
                            jdbc.queryForObject(
                                    "SELECT EXISTS(SELECT 1 FROM CC_ORDER_CUSTOMIZATION WHERE"
                                            + " order_id=?)",
                                    Boolean.class,
                                    input.orderId()))) {
                throw new IllegalArgumentException("定制商品质量或履约问题请在原订单申请退款或联系商家");
            }
            customer = order.getUserId();
        }
        Long owner = customer;
        var keys = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    var statement =
                            connection.prepareStatement(
                                    """
                                    INSERT INTO CC_AFTER_CARE(scope_org_no,customer_id,original_order_id,kind,status,subject,problem)
                                    VALUES (?,?,?,?,'NEW',?,?)
                                    """,
                                    java.sql.Statement.RETURN_GENERATED_KEYS);
                    statement.setString(1, shop);
                    statement.setObject(2, owner);
                    statement.setObject(3, input.orderId());
                    statement.setString(4, input.kind());
                    statement.setString(5, required(input.subject(), 100, "首饰名称"));
                    statement.setString(6, required(input.problem(), 500, "问题说明"));
                    return statement;
                },
                keys);
        long id = java.util.Objects.requireNonNull(keys.getKey()).longValue();
        event(id, 1, "APPLY", Map.of());
        return id;
    }

    /** 已付款或有真实档案的顾客才可被人工关联, 不接受外工作室用户编号. */
    private void requireCustomer(long customer, String shop) {
        if (!Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS(SELECT 1 FROM CC_CUSTOMER_PROFILE WHERE scope_org_no=? AND user_id=?
                          UNION ALL SELECT 1 FROM mall_order WHERE scope_org_no=? AND user_id=? AND pay_time IS NOT NULL)
                        """,
                        Boolean.class,
                        shop,
                        customer,
                        shop,
                        customer))) {
            throw new IllegalArgumentException("顾客不在本工作室范围内");
        }
    }

    /** 替代保修默认起算方式的猜测, 给商家展示明确的待核对状态. */
    private String warranty(Case care) {
        if (care.original() == null) {
            return "EXTERNAL";
        }
        Policy policy =
                readPolicy(
                        care.organization(),
                        new OrgActionScope(false, List.of(care.organization())));
        if (policy.basis() == null) {
            return "UNCONFIGURED";
        }
        var order = orders.getById(care.original());
        java.util.Date started =
                order == null
                        ? null
                        : "PAYMENT".equals(policy.basis())
                                ? order.getPayTime()
                                : order.getConfirmTime();
        if (started == null) {
            return "PENDING";
        }
        var expires =
                started.toInstant()
                        .atZone(java.time.ZoneId.systemDefault())
                        .plusDays(policy.days());
        return expires.toInstant().isAfter(care.createdAt().toInstant()) ? "COVERED" : "EXPIRED";
    }

    /** 记录实际往返物流金额及承担方, 质量问题不得由消费者承担. */
    private Map<String, Object> logistics(Action input, Boolean quality) {
        var details = new LinkedHashMap<>(note(input));
        String bearer = input.bearer() == null ? "CUSTOMER" : input.bearer();
        if (!Set.of("SHOP", "CUSTOMER").contains(bearer)
                || Boolean.TRUE.equals(quality) && !"SHOP".equals(bearer)) {
            throw new IllegalArgumentException("质量问题往返运费由商家承担");
        }
        details.put("carrier", required(input.carrier(), 60, "实际物流公司或交接方式"));
        BigDecimal freight = money(input.freight());
        if ("到店交接".equals(input.carrier()) && freight.signum() == 0) {
            details.put("tracking", "");
        } else {
            details.put("tracking", required(input.tracking(), 60, "实际物流单号"));
        }
        details.put("freight", freight);
        details.put("bearer", bearer);
        return details;
    }

    /** 每次实际处理都保留可回溯的公开说明. */
    private Map<String, Object> note(Action input) {
        return Map.of("note", required(input.note(), 500, "处理说明"));
    }

    /** 金额由服务端验证, 仅接受人民币两位小数且不超过支付支持范围. */
    private BigDecimal money(BigDecimal amount) {
        if (amount == null
                || amount.signum() < 0
                || amount.scale() > 2
                || amount.compareTo(new BigDecimal("999999.99")) > 0) {
            throw new IllegalArgumentException("金额无效, 应为非负且最多两位小数");
        }
        return amount;
    }

    /** 限制可见文字为必要的实际业务信息. */
    private String required(String value, int size, String field) {
        if (value == null || value.isBlank() || value.length() > size) {
            throw new IllegalArgumentException(field + "必填且最多 " + size + " 字");
        }
        return value.trim();
    }

    /** 商家动作检查该权限的实际范围, 顾客动作仅按本人身份匹配. */
    private void checkAccess(Case care, OrgActionScope scope, Long owner) {
        if (owner != null) {
            if (!owner.equals(care.customer())
                    || !care.organization().equals(organizations.defaultOrganization())) {
                throw new IllegalArgumentException("售后记录不存在");
            }
        } else {
            requireScope(scope, care.organization());
        }
    }

    /** 未归属数据不出现在工作室业务接口. */
    private void requireScope(OrgActionScope scope, String shop) {
        if (shop == null || !scope.permits(shop)) {
            throw new IllegalArgumentException("售后记录不在当前工作室范围");
        }
    }

    /** 新建顾客预约使用已启用的服务端配置. */
    private String defaultShop() {
        String shop = organizations.defaultOrganization();
        if (shop == null) {
            throw new IllegalArgumentException("当前店铺尚未开放售后服务");
        }
        return shop;
    }

    /** 锁定需要写入的售后单, 串行报价确认与制作流转. */
    private Case find(long id, boolean lock) {
        return jdbc
                .query(
                        "SELECT * FROM CC_AFTER_CARE WHERE id=?" + (lock ? " FOR UPDATE" : ""),
                        (row, index) -> map(row),
                        id)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("售后记录不存在"));
    }

    /** 只读取当前售后单原定制订单拥有的冻结设计. */
    private String originalDesign(Case care) {
        if (care.original() == null || care.customer() == null) {
            return null;
        }
        return jdbc
                .queryForList(
                        """
                        SELECT s.configuration_json FROM CC_ORDER_CUSTOMIZATION c
                            JOIN CC_DESIGN_SNAPSHOT s ON s.id=c.snapshot_id
                        WHERE c.order_id=? AND s.user_id=?
                        """,
                        String.class,
                        care.original(),
                        care.customer())
                .stream()
                .findFirst()
                .orElse(null);
    }

    /** 明确读取业务归属、快照和关联订单号. */
    private Case map(java.sql.ResultSet row) throws java.sql.SQLException {
        return new Case(
                row.getLong("id"),
                row.getString("scope_org_no"),
                row.getObject("customer_id", Long.class),
                row.getObject("original_order_id", Integer.class),
                row.getObject("service_order_id", Integer.class),
                row.getString("kind"),
                row.getString("status"),
                row.getString("subject"),
                row.getString("problem"),
                row.getInt("revision"),
                row.getObject("quality_problem", Boolean.class),
                row.getString("offer_json"),
                row.getBoolean("keep_old_parts"),
                row.getTimestamp("updated_at"),
                row.getTimestamp("created_at"));
    }

    /** 将服务记录转换为必要的业务字段, 不混入人员联系方式或支付凭据. */
    private Map<String, Object> summary(Case care) {
        var result = new LinkedHashMap<String, Object>();
        result.put("id", care.id());
        result.put("status", care.state());
        result.put("kind", care.kind());
        result.put("subject", care.subject());
        result.put("problem", care.problem());
        result.put("originalOrderId", care.original());
        result.put("revision", care.revision());
        result.put("updatedAt", care.updatedAt());
        result.put("hasCustomer", care.customer() != null);
        return result;
    }

    /** 旧页面数据不能继续变更已流转工单. */
    private void revision(Case care, int revision) {
        if (care.revision() != revision) {
            throw new IllegalArgumentException("售后状态已变更, 请刷新后重试");
        }
    }

    /** 业务状态不可越级. */
    private void need(Case care, String... states) {
        if (!Set.of(states).contains(care.state())) {
            throw new IllegalArgumentException("当前售后状态不允许该操作");
        }
    }

    /** 业务状态与可追溯事件在同一事务提交. */
    private void transition(Case care, String state, String action, Map<String, Object> details) {
        jdbc.update(
                "UPDATE CC_AFTER_CARE SET status=?,revision=revision+1 WHERE id=?",
                state,
                care.id());
        event(care.id(), care.revision() + 1, action, details);
    }

    /** 将报价、物流及顾客决定以公开可读字段追加到历史. */
    private void event(long id, int revision, String action, Map<String, Object> details) {
        jdbc.update(
                "INSERT INTO CC_AFTER_CARE_EVENT(care_id,revision,action,details_json) VALUES"
                        + " (?,?,?,?)",
                id,
                revision,
                action,
                JsonContract.write(details));
    }
}
