package com.platform.modules.community;

import com.platform.common.utils.JsonContract;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 复用审核通过的灵感作品, 补充官方运营、收藏与真实订单归因. */
@Service
@RequiredArgsConstructor
public class InspirationService {
    private final JdbcTemplate jdbc;
    private final BusinessOrganization studio;

    /** 已审核作品关联官方实物或定制模板, 推荐次序可独立维护. */
    public record Feature(Integer goodsId, int rank) {}

    /** 官方作品必须使用已登记实拍素材. */
    public record Official(
            String title, String description, List<String> images, Feature feature) {}

    /** 商家仅看已确认工作室作品及从真实表统计的去重成果. */
    public Map<String, Object> list(OrgActionScope scope, int page, String filter) {
        if (page < 1
                || page > 10000
                || filter != null && !List.of("OFFICIAL", "RECOMMENDED").contains(filter)) {
            throw new IllegalArgumentException("筛选或分页参数无效");
        }
        var args = new ArrayList<Object>();
        String query =
                """
                FROM CC_COMMUNITY_POST p LEFT JOIN CC_INSPIRATION_FEATURE f ON f.post_id=p.id
                LEFT JOIN mall_goods g ON g.id=f.goods_id
                WHERE p.status='PUBLISHED'
                """
                        + scope.andWhere("p.scope_org_no", args);
        if ("OFFICIAL".equals(filter)) {
            query += " AND f.official=1";
        }
        if ("RECOMMENDED".equals(filter)) {
            query += " AND f.recommend_rank>0";
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) " + query, Long.class, args.toArray());
        args.add((page - 1) * 20);
        var records =
                jdbc.queryForList(
                        """
                        SELECT p.id,p.title,f.goods_id AS goodsId,g.name AS goodsName,
                          COALESCE(f.official,0) AS official,COALESCE(f.recommend_rank,0) AS `rank`,
                          (SELECT COUNT(*) FROM CC_INSPIRATION_MARK m WHERE m.post_id=p.id AND m.action='VIEW') AS views,
                          (SELECT COUNT(DISTINCT m.customer_id) FROM CC_INSPIRATION_MARK m
                              WHERE m.post_id=p.id AND m.action IN ('BUY','DESIGN')) AS clicks,
                          (SELECT COUNT(*) FROM CC_INSPIRATION_LINK m WHERE m.post_id=p.id AND m.entity_kind='REQUEST') AS requests,
                          (SELECT COUNT(*) FROM CC_INSPIRATION_LINK m JOIN mall_order o ON o.id=m.entity_id
                              WHERE m.post_id=p.id AND m.entity_kind='ORDER' AND o.scope_org_no=p.scope_org_no AND o.pay_time IS NOT NULL) AS paidOrders,
                          (SELECT COALESCE(SUM(o.actual_price),0) FROM CC_INSPIRATION_LINK m JOIN mall_order o ON o.id=m.entity_id
                              WHERE m.post_id=p.id AND m.entity_kind='ORDER' AND o.scope_org_no=p.scope_org_no AND o.pay_time IS NOT NULL) AS paidAmount
                        """
                                + query
                                + " ORDER BY COALESCE(f.recommend_rank,0) DESC,p.id DESC LIMIT 20"
                                + " OFFSET ?",
                        args.toArray());
        return Map.of("total", total, "records", records);
    }

    /** 关联商品在相同工作室且在售, 维护推荐不会修改原作者信息. */
    @Transactional
    public void feature(long postId, Feature input, OrgActionScope scope) {
        var rows =
                jdbc.queryForList(
                        "SELECT scope_org_no FROM CC_COMMUNITY_POST WHERE id=? AND"
                            + " status='PUBLISHED' FOR UPDATE",
                        String.class,
                        postId);
        if (rows.isEmpty() || rows.getFirst() == null || !scope.permits(rows.getFirst())) {
            throw new IllegalArgumentException("未公开、历史无归属或范围外的作品不能推荐");
        }
        saveFeature(postId, input, rows.getFirst(), false);
    }

    /** 发布使用工作室登记的真实图片, 以官方身份展示并审计员工操作. */
    @Transactional
    public long official(Official input, String shop, OrgActionScope scope) {
        if (!scope.permits(shop)
                || shop == null
                || input.images() == null
                || input.images().isEmpty()
                || input.images().size() > 6
                || input.feature() == null) {
            throw new IllegalArgumentException("请选择本工作室的实拍图并填写作品");
        }
        for (String url : input.images()) {
            if (url == null
                    || !Boolean.TRUE.equals(
                            jdbc.queryForObject(
                                    """
                                    SELECT EXISTS(SELECT 1 FROM SYS_OSS WHERE URL=? AND CREATE_USER_ORG_NO=?)
                                    """,
                                    Boolean.class,
                                    url,
                                    shop))) {
                throw new IllegalArgumentException("实拍图未通过本工作室的图片登记");
            }
        }
        var key = new GeneratedKeyHolder();
        String request = UUID.randomUUID().toString();
        jdbc.update(
                connection -> {
                    var statement =
                            connection.prepareStatement(
                                    """
                                    INSERT INTO CC_COMMUNITY_POST(user_id,request_key,request_hash,kind,title,content,
                                        images_json,status,scope_org_no) VALUES (0,?,SHA2(?,256),'FINISHED',?,?,?,'PUBLISHED',?)
                                    """,
                                    java.sql.Statement.RETURN_GENERATED_KEYS);
                    statement.setString(1, request);
                    statement.setString(2, request);
                    statement.setString(3, label(input.title(), 60));
                    statement.setString(4, label(input.description(), 2000));
                    statement.setString(5, JsonContract.write(input.images()));
                    statement.setString(6, shop);
                    return statement;
                },
                key);
        long id = java.util.Objects.requireNonNull(key.getKey()).longValue();
        saveFeature(id, input.feature(), shop, true);
        return id;
    }

    /** 公开入口只对当前工作室尚在售可用的作品给出转化目标. */
    public Map<String, Object> publicTarget(long postId) {
        String shop = studio.defaultOrganization();
        var rows =
                jdbc.queryForList(
                        """
                        SELECT p.id,p.kind AS kind,COALESCE(f.official,0) AS official,
                            COALESCE(f.recommend_rank,0) AS `rank`, g.id AS goodsId,
                            EXISTS(SELECT 1 FROM CC_CUSTOM_PRODUCT c WHERE c.goods_id=g.id AND c.enabled=1) AS customTemplate
                        FROM CC_COMMUNITY_POST p LEFT JOIN CC_INSPIRATION_FEATURE f ON f.post_id=p.id
                        LEFT JOIN mall_goods g ON g.id=COALESCE(f.goods_id,
                            CAST(JSON_UNQUOTE(JSON_EXTRACT(p.design_json,'$.goodsId')) AS UNSIGNED))
                          AND g.scope_org_no=p.scope_org_no AND g.is_on_sale=1 AND g.is_delete=0
                        WHERE p.id=? AND p.scope_org_no=? AND p.status='PUBLISHED'
                        """,
                        postId,
                        shop);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("内容不存在或已下架");
        }
        return rows.getFirst();
    }

    /** 向灵感运营展示本工作室可关联的在售款式, 不读取价格和库存. */
    public List<Map<String, Object>> goods(OrgActionScope scope, String query) {
        var args = new ArrayList<Object>();
        String where = scope.andWhere("scope_org_no", args);
        if (query != null && !query.isBlank()) {
            where += " AND INSTR(name,?)>0";
            args.add(query.trim());
        }
        return jdbc.queryForList(
                "SELECT id,name FROM mall_goods WHERE is_delete=0 AND is_on_sale=1"
                        + where
                        + " ORDER BY id DESC LIMIT 50",
                args.toArray());
    }

    /** 访问、同款点击及收藏只以真实登录身份记一次, 无匿名经营统计. */
    @Transactional
    public Map<String, Object> mark(long id, long customer, String action, boolean enabled) {
        if (action == null || !List.of("VIEW", "BUY", "DESIGN", "FAVORITE").contains(action)) {
            throw new IllegalArgumentException("灵感互动类型无效");
        }
        var target = publicTarget(id);
        if (List.of("BUY", "DESIGN").contains(action) && target.get("goodsId") == null) {
            throw new IllegalArgumentException("当前作品暂未关联可用同款");
        }
        if (!enabled && "FAVORITE".equals(action)) {
            jdbc.update(
                    """
                    DELETE FROM CC_INSPIRATION_MARK WHERE post_id=? AND customer_id=? AND action='FAVORITE'
                    """,
                    id,
                    customer);
        } else {
            jdbc.update(
                    """
                    INSERT INTO CC_INSPIRATION_MARK(post_id,customer_id,action) VALUES (?,?,?)
                    ON DUPLICATE KEY UPDATE last_at=CURRENT_TIMESTAMP
                    """,
                    id,
                    customer,
                    action);
        }
        target.put(
                "favorite",
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
                                SELECT EXISTS(SELECT 1 FROM CC_INSPIRATION_MARK WHERE post_id=? AND customer_id=? AND action='FAVORITE')
                                """,
                                Boolean.class,
                                id,
                                customer)));
        target.put("favoriteCount", jdbc.queryForObject(
                "SELECT COUNT(*) FROM CC_INSPIRATION_MARK WHERE post_id=? AND action='FAVORITE'",
                Long.class, id));
        return target;
    }

    /** 个人收藏仅保留已公开作品, 原作品撤下后不再对外显示. */
    public List<Map<String, Object>> favorites(long customer) {
        return jdbc.queryForList(
                """
                SELECT p.id,p.title,p.kind,p.content,CAST(p.images_json AS CHAR CHARACTER SET utf8mb4) AS imagesJson,
                  CAST(p.design_json AS CHAR CHARACTER SET utf8mb4) AS designJson,
                  p.create_time AS createTime,COALESCE(f.official,0) AS official,
                  u.nickname AS authorNickname,u.head_img_url AS authorAvatar,
                  (SELECT COUNT(*) FROM CC_COMMUNITY_LIKE l WHERE l.post_id=p.id) AS likes,
                  (SELECT COUNT(*) FROM CC_INSPIRATION_MARK f0 WHERE f0.post_id=p.id AND f0.action='FAVORITE') AS favoriteCount
                FROM CC_INSPIRATION_MARK m JOIN CC_COMMUNITY_POST p ON p.id=m.post_id
                LEFT JOIN CC_INSPIRATION_FEATURE f ON f.post_id=p.id
                LEFT JOIN WX_USER u ON u.id=p.user_id
                WHERE m.customer_id=? AND m.action='FAVORITE' AND p.status='PUBLISHED' AND p.scope_org_no=?
                ORDER BY m.last_at DESC,p.id DESC LIMIT 100
                """,
                customer,
                studio.defaultOrganization());
    }

    /** 从记录中查找本人七天内确实点击过、匹配现行商品的入口. */
    public Long trustedSource(Long post, long customer, int goods, boolean design) {
        if (post == null || post <= 0) {
            return null;
        }
        try {
            var target = publicTarget(post);
            if (!(target.get("goodsId") instanceof Number id) || id.intValue() != goods) {
                return null;
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        boolean eligible =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
                                SELECT EXISTS(SELECT 1 FROM CC_INSPIRATION_MARK WHERE post_id=? AND customer_id=? AND action=?
                                  AND last_at>=DATE_SUB(NOW(),INTERVAL 7 DAY))
                                """,
                                Boolean.class,
                                post,
                                customer,
                                design ? "DESIGN" : "BUY"));
        return eligible ? post : null;
    }

    /** 交易开始时绑定真实申请, 之后按数据库内保存的作品归因. */
    public void linkRequest(long requestId, Long post) {
        recordLink("REQUEST", requestId, post);
    }

    /** 普通购买或正式定制结束时, 在当前建单事务插入实际转化事实. */
    public void linkOrder(long orderId, Long post) {
        recordLink("ORDER", orderId, post);
    }

    /** 从已存在的定制申请继承归因, 支付后只对同一笔订单统计一次. */
    public void inheritRequest(long requestId, long orderId) {
        jdbc.update(
                """
                INSERT INTO CC_INSPIRATION_LINK(entity_kind,entity_id,post_id)
                SELECT 'ORDER',?,post_id FROM CC_INSPIRATION_LINK WHERE entity_kind='REQUEST' AND entity_id=?
                ON DUPLICATE KEY UPDATE entity_id=entity_id
                """,
                orderId,
                requestId);
    }

    /** 同一申请或订单保存第一次校验通过的归因, 重试不重复统计. */
    private void recordLink(String kind, long id, Long source) {
        if (source != null) {
            jdbc.update(
                    """
                    INSERT INTO CC_INSPIRATION_LINK(entity_kind,entity_id,post_id) VALUES (?,?,?)
                    ON DUPLICATE KEY UPDATE entity_id=entity_id
                    """,
                    kind,
                    id,
                    source);
        }
    }

    /** 验证推荐目标落在本工作室, 推荐等级为空的作品可自然显示. */
    private void saveFeature(long postId, Feature form, String shop, boolean official) {
        if (form.rank() < 0
                || form.rank() > 1000
                || form.goodsId() != null
                        && !Boolean.TRUE.equals(
                                jdbc.queryForObject(
                                        """
                                        SELECT EXISTS(SELECT 1 FROM mall_goods WHERE id=? AND scope_org_no=? AND is_delete=0 AND is_on_sale=1)
                                        """,
                                        Boolean.class,
                                        form.goodsId(),
                                        shop))) {
            throw new IllegalArgumentException("推荐顺序或本工作室在售商品无效");
        }
        jdbc.update(
                """
                INSERT INTO CC_INSPIRATION_FEATURE(post_id,goods_id,official,recommend_rank) VALUES (?,?,?,?)
                ON DUPLICATE KEY UPDATE goods_id=VALUES(goods_id),recommend_rank=VALUES(recommend_rank)
                """,
                postId,
                form.goodsId(),
                official,
                form.rank());
    }

    /** 官方作品标题与说明保存为普通文本. */
    private String label(String value, int limit) {
        if (value == null || value.isBlank() || value.length() > limit) {
            throw new IllegalArgumentException("作品名称或说明未填写完整");
        }
        return value.trim();
    }
}
