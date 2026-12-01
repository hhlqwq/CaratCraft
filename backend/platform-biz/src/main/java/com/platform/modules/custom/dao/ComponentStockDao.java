package com.platform.modules.custom.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.platform.modules.custom.entity.ComponentStockEntity;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 组件库存数据访问 / Component stock data access. */
@Mapper
public interface ComponentStockDao extends BaseMapper<ComponentStockEntity> {
    String SHARED_OPTION =
            """
             FROM CC_COMPONENT_OPTION o JOIN mall_goods g ON g.id=o.goods_id
             JOIN CC_MATERIAL m ON m.id=o.material_id AND m.scope_org_no=g.scope_org_no
             WHERE o.goods_id=#{goodsId} AND o.component_type=#{type} AND o.option_code=#{code}
            """;

    /** 明确区分共享物料和历史库存, 损坏的链接不得回落到旧库存. */
    @Select(
            "SELECT material_id FROM CC_COMPONENT_OPTION WHERE goods_id=#{goodsId} AND"
                + " component_type=#{type} AND option_code=#{code}")
    Long materialId(
            @Param("goodsId") int goodsId, @Param("type") String type, @Param("code") String code);

    /** 读取模板所在工作室的实际共享余额. */
    @Select("SELECT m.stock" + SHARED_OPTION)
    Integer sharedBalance(
            @Param("goodsId") int goodsId, @Param("type") String type, @Param("code") String code);

    /** 新制作只从共享库存扣一次, 工作室及余额由同一个更新语句校验. */
    @Update(
            "UPDATE CC_MATERIAL m JOIN CC_COMPONENT_OPTION o ON o.material_id=m.id JOIN mall_goods"
                + " g ON g.id=o.goods_id AND g.scope_org_no=m.scope_org_no SET"
                + " m.stock=m.stock-#{quantity} WHERE o.goods_id=#{goodsId} AND"
                + " o.component_type=#{type} AND o.option_code=#{code} AND m.stock>=#{quantity}")
    int deductShared(
            @Param("goodsId") int goodsId,
            @Param("type") String type,
            @Param("code") String code,
            @Param("quantity") int quantity);

    /** 原事务取消或制作退料时按稳定材料身份回补共享库存. */
    @Update(
            "UPDATE CC_MATERIAL m JOIN CC_COMPONENT_OPTION o ON o.material_id=m.id"
                    + " JOIN mall_goods g ON g.id=o.goods_id AND g.scope_org_no=m.scope_org_no"
                    + " SET m.stock=m.stock+#{quantity} WHERE o.goods_id=#{goodsId}"
                    + " AND o.component_type=#{type} AND o.option_code=#{code}")
    int restoreShared(
            @Param("goodsId") int goodsId,
            @Param("type") String type,
            @Param("code") String code,
            @Param("quantity") int quantity);

    /** 共享库存流水保留材料主键、模板旧键和实际余额. */
    @org.apache.ibatis.annotations.Insert(
            "INSERT INTO"
                + " CC_STOCK_LOG(goods_id,component_type,option_code,material_id,quantity_delta,balance,operator_name,reason)"
                + " SELECT"
                + " o.goods_id,o.component_type,o.option_code,m.id,#{delta},m.stock,#{operator},#{reason}"
                    + SHARED_OPTION)
    int logShared(
            @Param("goodsId") int goodsId,
            @Param("type") String type,
            @Param("code") String code,
            @Param("delta") int delta,
            @Param("operator") String operator,
            @Param("reason") String reason);

    /** 按模板别名分派唯一库存源, 保留旧工单和冻结订单流水. */
    default int logMovement(
            Integer goodsId, String type, String code, int delta, String operator, String reason) {
        return materialId(goodsId, type, code) == null
                ? logLegacy(goodsId, type, code, delta, operator, reason)
                : logShared(goodsId, type, code, delta, operator, reason);
    }

    /** 与余额修改处于同一事务, 流水写失败时余额必须回滚. */
    @org.apache.ibatis.annotations.Insert(
            "INSERT INTO"
                + " CC_STOCK_LOG(goods_id,component_type,option_code,quantity_delta,balance,operator_name,reason)"
                + " SELECT goods_id,component_type,option_code,#{delta},stock,#{operator},#{reason}"
                + " FROM CC_COMPONENT_STOCK WHERE goods_id=#{goodsId} AND component_type=#{type}"
                + " AND option_code=#{code}")
    int logLegacy(
            @Param("goodsId") Integer goodsId,
            @Param("type") String type,
            @Param("code") String code,
            @Param("delta") int delta,
            @Param("operator") String operator,
            @Param("reason") String reason);

    /** 初始化库存为0, 重复导入不重置已有余额. */
    @org.apache.ibatis.annotations.Insert(
            "INSERT INTO CC_COMPONENT_STOCK(goods_id,component_type,option_code,stock,update_time)"
                    + " VALUES(#{goodsId},#{type},#{code},0,NOW()) ON DUPLICATE KEY UPDATE"
                    + " goods_id=goods_id")
    int initialize(
            @Param("goodsId") Integer goodsId,
            @Param("type") String type,
            @Param("code") String code);

    /** 依据订单冻结的稳定材料代码恢复实际用量, 不依赖当前配置是否启用. */
    @Update(
            "UPDATE CC_COMPONENT_STOCK SET stock=stock+#{quantity},update_time=NOW() WHERE"
                    + " goods_id=#{goodsId} AND component_type=#{type} AND option_code=#{code}")
    int restoreLegacy(
            @Param("goodsId") Integer goodsId,
            @Param("type") String type,
            @Param("code") String code,
            @Param("quantity") int quantity);

    /**
     * 扣减组件库存 / Deducts component stock.
     *
     * @param goodsId 商品ID / goods id
     * @param componentType 组件类型 / component type
     * @param optionCode 选项代码 / option code
     * @param quantity 扣减数量 / quantity to deduct
     * @return 影响行数 / affected rows
     */
    @Update(
            "UPDATE CC_COMPONENT_STOCK SET stock = stock - #{quantity} "
                    + "WHERE goods_id = #{goodsId} AND component_type = #{componentType} "
                    + "AND option_code = #{optionCode} AND stock >= #{quantity}")
    int deductLegacy(
            @Param("goodsId") Integer goodsId,
            @Param("componentType") String componentType,
            @Param("optionCode") String optionCode,
            @Param("quantity") int quantity);

    /** 原报价绑定、售后和制作流程由同一入口写入一个余额源. */
    default int deductStock(Integer goodsId, String type, String code, int quantity) {
        return materialId(goodsId, type, code) == null
                ? deductLegacy(goodsId, type, code, quantity)
                : deductShared(goodsId, type, code, quantity);
    }

    /** 冻结单据退料使用与领料相同的稳定材料映射. */
    default int restoreStock(Integer goodsId, String type, String code, int quantity) {
        return materialId(goodsId, type, code) == null
                ? restoreLegacy(goodsId, type, code, quantity)
                : restoreShared(goodsId, type, code, quantity);
    }
}
