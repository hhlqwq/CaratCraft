package com.platform.modules.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.service.FormalCustomization;
import com.platform.modules.mall.entity.MallCartEntity;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;
import com.platform.modules.sys.service.ServiceSettings;
import com.platform.modules.wx.entity.WxUserEntity;

import lombok.RequiredArgsConstructor;

import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 联系确认只记录购买需求和业务快照, 库存留给实际订单. */
@Service
@RequiredArgsConstructor
public class PurchaseIntentService {
    private static final String SUMMARY =
            "id, status, revision, goods_name AS goodsName, amount, design_id AS designId,"
            + " created_at AS createdAt, updated_at AS updatedAt";
    private static final Set<String> OPEN = Set.of("PENDING", "CONTACTED");

    private final JdbcTemplate jdbc;
    private final BusinessOrganization organizations;
    private final ServiceSettings settings;
    private final CartApplicationService carts;
    private final CheckoutPricingService pricing;
    private final MallGoodsService goods;
    private final FormalCustomization customization;
    private final LegalDocumentService legal;

    /** 顾客核对的项目标识和数量. */
    public record Item(Integer goodsId, Integer productId, Integer number) {}

    /** 提交经顾客核对的结算和本次联系方式授权. */
    public record Submit(String type, String checkoutId, String requestKey, BigDecimal expectedAmount,
            List<Item> items, String phone, boolean consent, Long designId, Integer quoteVersion,
            Integer termsVersion) {}

    /** 商家只登记明确状态转换, 数值修订用于并发保护. */
    public record Action(int revision, String status, String note) {}

    /** 冻结用于联系的商品资料, 实际采购再次检查可售状态. */
    private record Product(Item item, String name, String specification, String image, BigDecimal unitPrice) {}

    /** 用户重试同一结算得到原记录, 金额和定制报价由服务端核实. */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submit(WxUserEntity user, Submit form) {
        return submit(user, form, null);
    }

    /** 保存由服务器判定的联系号码来源, 沿用原有重试指纹. */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submit(WxUserEntity user, Submit form, ContactPhone.Source source) {
        return submit(user, form, source, null);
    }

    /** 用选中的本人收货资料生成联系需求, 保留提交时的收货人及地址. */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitWithAddress(WxUserEntity user, Submit form, int addressId) {
        if (addressId <= 0) throw new IllegalArgumentException("请选择收货地址");
        return submit(user, form, ContactPhone.Source.ADDRESS, addressId);
    }

    /** 共用冻结、幂等和交易校验, 不改变在线订单流程. */
    private Map<String, Object> submit(WxUserEntity user, Submit form, ContactPhone.Source source, Integer addressId) {
        if (form == null || form.requestKey() == null || !form.requestKey().matches("[A-Za-z0-9_-]{16,80}")
                || form.items() == null || form.items().isEmpty() || form.items().size() > 100
                || form.expectedAmount() == null || form.expectedAmount().signum() <= 0
                || !form.consent() || (addressId == null
                        && (form.phone() == null || !form.phone().matches("1[3-9][0-9]{9}")))) {
            throw new IllegalArgumentException("请核对商品和金额，并同意商家联系本次购买");
        }
        if (!Set.of("buy", "cart").contains(Objects.toString(form.type(), ""))) {
            throw new IllegalArgumentException("购买方式无效");
        }
        String key = "buy".equals(form.type()) ? "buy_" + form.checkoutId() : form.requestKey();
        if (("buy".equals(form.type()) && form.checkoutId() == null)
                || !key.matches("[A-Za-z0-9_-]{16,80}")) {
            throw new IllegalArgumentException("请重新进入结算");
        }
        String org = organizations.defaultOrganization();
        if (org == null) throw new IllegalArgumentException("店铺暂不可提交购买需求");
        if (jdbc.queryForList("SELECT ID FROM WX_USER WHERE ID=? FOR UPDATE", Long.class, user.getId()).isEmpty()) {
            throw new IllegalArgumentException("请重新登录");
        }
        var fingerprint = (com.fasterxml.jackson.databind.node.ObjectNode) JsonContract.object(JsonContract.write(form));
        fingerprint.remove("requestKey");
        if (addressId != null) {
            fingerprint.remove("phone");
            fingerprint.put("addressId", addressId);
        }
        String digest = DigestUtils.sha256Hex(JsonContract.write(fingerprint));
        var prior = jdbc.queryForList("SELECT id,request_digest,scope_org_no FROM CC_PURCHASE_INTENT"
                + " WHERE user_id=? AND request_key=?", user.getId(), key);
        if (!prior.isEmpty()) {
            var row = prior.getFirst();
            if (!digest.equals(row.get("request_digest")) || !org.equals(row.get("scope_org_no"))) {
                throw new IllegalArgumentException("本次结算已提交，请查看原购买需求");
            }
            return detail(number(row.get("id")).longValue(), user.getId(), null);
        }
        if (!settings.contactCommerce()) throw new IllegalArgumentException("店铺经营模式已变更，请返回结算");
        legal.requireAccepted(user.getId());
        var checkout = addressId == null ? carts.checkoutForContact(user, form.type(), form.checkoutId())
                : carts.checkoutForContact(user, form.type(), form.checkoutId(), addressId);
        if (checkout.getCode() != 0 || checkout.getData() == null) throw new IllegalArgumentException(checkout.getMsg());
        var data = checkout.getData();
        BigDecimal amount = number(data.get("actualPrice"));
        if (amount.compareTo(form.expectedAmount()) != 0) throw new IllegalArgumentException("费用已变更，请返回结算核对");
        Long design = data.get("designSnapshotId") instanceof Number n ? n.longValue() : null;
        if (!Objects.equals(design, form.designId())) throw new IllegalArgumentException("请选择当前结算的定制设计");
        @SuppressWarnings("unchecked")
        var lines = (List<MallCartEntity>) data.get("checkedGoodsList");
        List<Product> products = freezeProducts(lines);
        List<Item> checked = products.stream().map(Product::item).toList();
        if (!canonical(checked).equals(canonical(form.items()))) throw new IllegalArgumentException("商品规格或数量已变更");
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("products", products);
        snapshot.put("subtotal", data.get("goodsTotalPrice"));
        snapshot.put("freight", data.get("freightPrice"));
        String phone = form.phone();
        if (addressId != null) {
            if (!(data.get("checkedAddress") instanceof com.platform.modules.mall.entity.MallAddressEntity address)
                    || !addressId.equals(address.getId()) || address.getUserName() == null || address.getUserName().isBlank()
                    || address.getDetailInfo() == null || address.getDetailInfo().isBlank()) {
                throw new IllegalArgumentException("请核对收货人和地址");
            }
            phone = new ContactPhone(address.getTelNumber(), ContactPhone.Source.ADDRESS).number();
            snapshot.put("shippingAddress", Map.of("name", address.getUserName(),
                    "region", address.getFullRegion(), "detail", address.getDetailInfo(), "phone", phone));
        }
        if (design != null) {
            var quote = customization.contactQuote(design, user.getId());
            verifyQuote(quote, form.quoteVersion(), amount);
            if (!jdbc.queryForList("""
                    SELECT id FROM CC_PURCHASE_INTENT WHERE user_id=? AND active_design_id=?
                    """, Long.class, user.getId(), design).isEmpty()) {
                throw new IllegalArgumentException("该作品已提交购买需求，请到提交记录查看");
            }
            snapshot.put("quote", quote);
            snapshot.put("termsVersion", legal.requireCustomPurchaseVersion(form.termsVersion()));
        }
        String title = products.getFirst().name() + (products.size() > 1 ? " 等" + products.size() + "款" : "");
        String contactNumber = phone;
        var generated = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO CC_PURCHASE_INTENT(scope_org_no,user_id,request_key,request_digest,
                      design_id,active_design_id,contact_phone,goods_name,amount,snapshot_json,contact_source)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, org);
            statement.setLong(2, user.getId());
            statement.setString(3, key);
            statement.setString(4, digest);
            statement.setObject(5, design);
            statement.setObject(6, design);
            statement.setString(7, contactNumber);
            statement.setString(8, title);
            statement.setBigDecimal(9, amount);
            statement.setString(10, JsonContract.write(snapshot));
            statement.setString(11, source == null ? null : source.name());
            return statement;
        }, generated);
        return detail(Objects.requireNonNull(generated.getKey()).longValue(), user.getId(), null);
    }

    /** 详情中的手机号和设计图只对本人或有读取权限的员工返回. */
    public Map<String, Object> detail(long id, Long userId, OrgActionScope scope) {
        var args = new ArrayList<Object>();
        args.add(id);
        var rows = jdbc.queryForList("SELECT " + SUMMARY + ",contact_phone AS phone,contact_source AS contactSource,contact_note AS note,"
                + "snapshot_json FROM CC_PURCHASE_INTENT WHERE id=?" + boundary(userId, scope, args),
                args.toArray());
        if (rows.isEmpty()) throw new IllegalArgumentException("购买需求不存在或无权查看");
        var row = rows.getFirst();
        row.put("snapshot", JsonContract.object((String) row.remove("snapshot_json")));
        if (userId == null && row.get("designId") != null && OPEN.contains(row.get("status"))) {
            // 严格关联本次购买时确认的报价, 不以其他工作室或其他修订的过期时间作判断.
            var snapshot = (com.fasterxml.jackson.databind.JsonNode) row.get("snapshot");
            int version = snapshot.path("quote").path("formalQuoteVersion").asInt();
            jdbc.queryForList("""
                    SELECT r.id FROM CC_PURCHASE_INTENT i
                    JOIN CC_CUSTOM_REQUEST r ON r.snapshot_id=i.active_design_id
                        AND r.scope_org_no=i.scope_org_no AND r.user_id=i.user_id
                    JOIN CC_CUSTOM_FORMAL_QUOTE q ON q.request_id=r.id AND q.version=r.quote_version
                        AND q.design_revision=r.design_revision
                    WHERE i.id=? AND i.revision=? AND q.version=? AND q.expires_at<=NOW()
                    """, Long.class, id, row.get("revision"), version).stream().findFirst().ifPresent(requestId -> {
                row.put("quoteExpired", true);
                row.put("customRequestId", requestId);
            });
        }
        if (userId != null) row.remove("note");
        return row;
    }

    /** 按本人或操作授权范围分页, 列表省略联系方式和作品图片. */
    public List<Map<String, Object>> list(Long userId, OrgActionScope scope, String status, int page) {
        return list(userId, scope, status, page, null, null, "ALL", List.of());
    }

    /** 商家在需求原表按当前修订筛选提醒, 顾客不会收到员工提醒字段. */
    public List<Map<String, Object>> list(Long userId, OrgActionScope scope, String status, int page, String staff,
            OrgActionScope contactScope, String reminders, List<Long> ids) {
        if (!Set.of("ALL", "PENDING", "IGNORED").contains(reminders) || page < 1 || page > 1000) throw new IllegalArgumentException("页码无效");
        var args = new ArrayList<Object>();
        String where = boundary(userId, scope, args) + StaffReminders.idFilter("i.id", ids, args);
        if (status != null && !status.isBlank()) {
            if (!Set.of("PENDING", "CONTACTED", "CONFIRMED", "CANCELLED").contains(status)) {
                throw new IllegalArgumentException("购买需求状态无效");
            }
            where += " AND status=?";
            args.add(status);
        }
        String ignored = "EXISTS (SELECT 1 FROM CC_STAFF_REMINDER_IGNORE m WHERE m.staff_id=?"
                + " AND m.kind='CONTACT' AND m.target_id=i.id AND m.business_revision=i.revision)";
        if (staff != null && !"ALL".equals(reminders)) {
            where += " AND i.status IN ('PENDING','CONTACTED')" + contactScope.andWhere("i.scope_org_no", args)
                    + ("PENDING".equals(reminders) ? " AND NOT " : " AND ") + ignored;
            args.add(staff);
        }
        args.add((page - 1) * 20);
        if (staff == null) {
            return jdbc.queryForList("SELECT " + SUMMARY + " FROM CC_PURCHASE_INTENT i WHERE 1=1"
                    + where + " ORDER BY id DESC LIMIT 20 OFFSET ?", args.toArray());
        }
        var projectionArgs = new ArrayList<Object>();
        String projection = ",CASE WHEN i.status IN ('PENDING','CONTACTED')" + contactScope.andWhere("i.scope_org_no", projectionArgs)
                + " THEN IF(" + ignored + ",'IGNORED','PENDING') END AS reminder";
        projectionArgs.add(staff);
        projectionArgs.addAll(args);
        return jdbc.queryForList("SELECT " + SUMMARY + projection + " FROM CC_PURCHASE_INTENT i WHERE 1=1"
                + where + " ORDER BY id DESC LIMIT 20 OFFSET ?", projectionArgs.toArray());
    }

    /** 顾客撤回时本人范围与商家操作权限分别校验. */
    @Transactional(rollbackFor = Exception.class)
    public void change(long id, Long userId, OrgActionScope scope, Action action) {
        String next = action == null ? "" : Objects.toString(action.status(), "");
        if (userId != null ? !"CANCELLED".equals(next) :
                !Set.of("CONTACTED", "CONFIRMED", "CANCELLED").contains(next)) {
            throw new IllegalArgumentException("请选择有效的处理操作");
        }
        var args = new ArrayList<Object>();
        args.add(id);
        var rows = jdbc.queryForList("""
                SELECT user_id,scope_org_no,status,revision,design_id,amount,snapshot_json
                FROM CC_PURCHASE_INTENT WHERE id=?
                """ + boundary(userId, scope, args) + " FOR UPDATE", args.toArray());
        if (rows.isEmpty()) throw new IllegalArgumentException("购买需求不存在或无权处理");
        var row = rows.getFirst();
        String previous = (String) row.get("status");
        if (previous.equals(next) || number(row.get("revision")).intValue() != action.revision()
                || (!OPEN.contains(previous) && !("CONFIRMED".equals(previous)
                        && userId == null && "CANCELLED".equals(next)))) {
            throw new IllegalArgumentException("记录已变更，请刷新后处理");
        }
        String note = userId == null ? Objects.toString(action.note(), "").strip() : "";
        if (note.length() > 300) throw new IllegalArgumentException("联系结果最多300字");
        if ("CONFIRMED".equals(next)) verifyCurrent(row);
        jdbc.update("""
                UPDATE CC_PURCHASE_INTENT SET status=?,revision=revision+1,
                    active_design_id=IF(?='CANCELLED',NULL,active_design_id),
                    contact_note=IF(?='',contact_note,?) WHERE id=?
                """, next, next, note, note, id);
    }

    /** 联系确认仍复查真实货品和正式报价, 待确认意向本身不占库存. */
    private void verifyCurrent(Map<String, Object> row) {
        JsonNode snapshot = JsonContract.object((String) row.get("snapshot_json"));
        BigDecimal subtotal = BigDecimal.ZERO;
        for (var product : snapshot.path("products")) {
            var item = product.path("item");
            var current = pricing.requireProduct(item.path("productId").asInt(), item.path("goodsId").asInt(), item.path("number").asInt());
            if (row.get("design_id") == null
                    && current.getRetailPrice().compareTo(product.path("unitPrice").decimalValue()) != 0) {
                throw new IllegalArgumentException("商品单价已变更，请联系顾客重新确认并提交");
            }
            subtotal = subtotal.add(current.getRetailPrice()
                    .multiply(BigDecimal.valueOf(item.path("number").asInt())));
        }
        if (row.get("design_id") instanceof Number design) {
            var quote = customization.contactQuote(design.longValue(), number(row.get("user_id")).longValue());
            verifyQuote(quote, snapshot.path("quote").path("formalQuoteVersion").asInt(), number(row.get("amount")));
        } else {
            BigDecimal freight = BigDecimal.valueOf(pricing.goodsFreight(subtotal));
            if (freight.compareTo(snapshot.path("freight").decimalValue()) != 0
                    || subtotal.add(freight).compareTo(number(row.get("amount"))) != 0) {
                throw new IllegalArgumentException("商品或运费已变更，请联系顾客重新确认并提交");
            }
        }
    }

    /** 同一报价版本和金额均须与顾客看到的结算一致. */
    private static void verifyQuote(JsonNode quote, Integer version, BigDecimal amount) {
        if (version == null || version != quote.path("formalQuoteVersion").asInt()
                || amount.compareTo(quote.path("totalPrice").decimalValue()) != 0) {
            throw new IllegalArgumentException("定制报价已变更，请重新确认");
        }
    }

    /** 查询条件由服务端身份或岗位范围提供. */
    private String boundary(Long userId, OrgActionScope scope, List<Object> args) {
        if (userId == null) return Objects.requireNonNull(scope).andWhere("scope_org_no", args);
        args.add(userId);
        args.add(organizations.defaultOrganization());
        return " AND user_id=? AND scope_org_no=?";
    }

    /** 以稳定规格顺序比较结算项目. */
    private static List<Item> canonical(List<Item> items) {
        if (items.stream().anyMatch(item -> item == null || item.goodsId() == null
                || item.productId() == null || item.number() == null)) throw new IllegalArgumentException("商品明细无效");
        return items.stream().sorted(Comparator.comparing(Item::productId).thenComparing(Item::goodsId)
                .thenComparing(Item::number)).toList();
    }

    /** 保存当前服务端可识别的商品名称及比较所需明细. */
    private List<Product> freezeProducts(List<MallCartEntity> lines) {
        return lines.stream().map(line -> {
            var goodsInfo = goods.getById(line.getGoodsId());
            return new Product(new Item(line.getGoodsId(), line.getProductId(), line.getNumber()),
                    goodsInfo.getName(), line.getGoodsSpecifitionNameValue(),
                    Objects.requireNonNullElse(line.getListPicUrl(), ""), line.getRetailPrice());
        }).toList();
    }

    /** 保持货币十进制, 数据库编号直接按精确数值读取. */
    private static BigDecimal number(Object value) {
        return new BigDecimal(value.toString());
    }
}
