package com.platform.modules.custom.service;

import com.platform.modules.mall.service.LegalDocumentService;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 现有环境完成结构升级后, 后台按已有工作室配置补齐参考资料. */
@Slf4j
@Component
public class JewelryReferenceBootstrap implements ApplicationRunner {
    private final JewelryReferenceCatalog referenceCatalog;
    private final LegalDocumentService legalDocuments;
    private final String environment;

    /** 使用部署原有环境配置控制参考商品是否适用于验收销售. */
    public JewelryReferenceBootstrap(
            JewelryReferenceCatalog referenceCatalog,
            LegalDocumentService legalDocuments,
            @Value("${caratcraft.environment:production}") String environment) {
        this.referenceCatalog = referenceCatalog;
        this.legalDocuments = legalDocuments;
        this.environment = environment;
    }

    /** 一次事务安装参考目录, 重复启动保持商家的实际修改. */
    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (legalDocuments.prepareDevelopmentPurchaseNotice(environment)) {
            log.info("已发布当前开发环境的默认定制购买须知");
        }
        if (referenceCatalog.install(environment)) log.info("珍会玩参考商品、材料和模板已登记");
        legalDocuments.prepareBrandDrafts();
    }
}
