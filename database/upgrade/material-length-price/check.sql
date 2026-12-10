SET @cc_material_price_scale = (SELECT COLUMN_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_MATERIAL'
        AND COLUMN_NAME='unit_price' AND IS_NULLABLE='NO');
SET @cc_option_price_scale = (SELECT COLUMN_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_COMPONENT_OPTION'
        AND COLUMN_NAME='price_delta' AND IS_NULLABLE='NO');
SET @cc_compatible = COALESCE(@cc_material_price_scale IN ('decimal(10,2)','decimal(13,5)')
    AND @cc_option_price_scale IN ('decimal(10,2)','decimal(13,5)'), 0);
SET @cc_complete = COALESCE(@cc_material_price_scale='decimal(13,5)'
    AND @cc_option_price_scale='decimal(13,5)', 0);
