package com.platform.modules.app.service;

import com.platform.modules.mall.service.ContactPhone;

import cn.binarywang.wx.miniapp.api.WxMaService;
import com.platform.modules.mall.service.LegalDocumentService;
import com.platform.modules.sys.service.ServiceSettings;
import com.platform.modules.sys.service.MiniappPhoneDiagnostics;
import com.platform.modules.sys.service.MiniappPhoneDiagnostics.Outcome;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import me.chanjar.weixin.common.error.WxErrorException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/** 仅向当前购买会话提供限时手机号授权, 不更新公开资料或客户档案. */
@Service
@RequiredArgsConstructor
public class PurchaseContactPhoneService {
    private final WxMaService wechat;
    private final StringRedisTemplate redis;
    private final LegalDocumentService legal;
    private final ServiceSettings settings;
    private final MiniappPhoneDiagnostics diagnostics;

    /** 通过微信核实号码, 客户端只收到掩码和与本次结算绑定的凭据. */
    public Map<String, String> authorize(long userId, String requestKey, String code, String clientAppId) {
        legal.requireAccepted(userId);
        if (code == null || code.isBlank() || code.length() > 256) {
            throw new IllegalArgumentException("微信未返回手机号，请重新授权");
        }
        String grant = UUID.randomUUID().toString();
        String key = redisKey(userId, requestKey, grant);
        long revision = -1;
        try {
            var active = settings.active(ServiceSettings.MINI);
            revision = active.revision();
            String appId = active.get("appid");
            if (appId.isBlank() || active.get("secret").isBlank()) {
                throw failure(Outcome.CONFIGURATION, null, revision, "店铺尚未配置微信手机号授权");
            }
            if (clientAppId != null && !clientAppId.isBlank() && !appId.equals(clientAppId)) {
                throw failure(Outcome.APP_ID_MISMATCH, null, revision, "当前小程序与店铺的微信应用不一致，请联系商家");
            }
            var number = wechat.getUserService().getPhoneNoInfo(code);
            String phone = number == null ? null : number.getPurePhoneNumber();
            if (phone == null || !phone.matches("1[3-9][0-9]{9}")) {
                throw failure(Outcome.NUMBER_UNSUPPORTED, null, revision, "请选择受支持的中国大陆手机号");
            }
            redis.opsForValue().set(key, phone, Duration.ofMinutes(30));
            diagnostics.record(Outcome.VERIFIED, null, revision);
            return Map.of("grant", grant, "masked", mask(phone));
        } catch (WxErrorException error) {
            Integer codeValue = error.getError() == null ? null : error.getError().getErrorCode();
            int value = codeValue == null ? -1 : codeValue;
            switch (value) {
                case 40029, 40163 -> throw failure(Outcome.CODE_INVALID, value, revision, "本次微信授权已失效，请重新授权");
                case 48001, 48002, 61004, 89249 -> throw failure(Outcome.PERMISSION, value, revision, "店铺的微信手机号权限暂不可用，请联系商家");
                case 40001, 40013, 40125, 42001 -> throw failure(Outcome.CONFIGURATION, value, revision, "店铺的微信服务配置暂不可用，请联系商家");
                default -> throw failure(Outcome.WECHAT_ERROR, codeValue, revision, "微信暂时无法验证手机号，请稍后重新授权");
            }
        } catch (org.springframework.dao.DataAccessException error) {
            throw failure(Outcome.STORAGE_ERROR, null, revision, "店铺暂时无法保存联系授权，请稍后重试");
        } catch (IllegalStateException error) {
            throw failure(Outcome.CONFIGURATION, null, revision, "无法读取店铺微信配置，请联系商家");
        }
    }

    /** 只返回交易页面需要的掩码. */
    public static String mask(String phone) {
        return phone.substring(0, 3) + "****" + phone.substring(7);
    }

    /** 消费者可转述固定原因码, 微信错误码仅供受权管理员查看. */
    private IllegalArgumentException failure(Outcome outcome, Integer code, long revision, String message) {
        diagnostics.record(outcome, code, revision);
        return new IllegalArgumentException(message);
    }

    /** 微信凭据和手填号码分别处理, 来源由服务端确认. */
    public ContactPhone resolve(long userId, String requestKey, String grant, String manualPhone) {
        if (manualPhone != null && !manualPhone.isBlank()) {
            if (grant != null && !grant.isBlank()) throw new IllegalArgumentException("请选择一种联系方式");
            return new ContactPhone(manualPhone.strip(), ContactPhone.Source.MANUAL);
        }
        return new ContactPhone(contactPhone(userId, requestKey, grant), ContactPhone.Source.WECHAT);
    }

    /** 凭据只可供同一账号和结算复核, 保留网络重试所需的有效期. */
    public String contactPhone(long userId, String requestKey, String grant) {
        String phone = redis.opsForValue().get(redisKey(userId, requestKey, grant));
        if (phone == null) throw new IllegalArgumentException("本次手机号授权已失效，请重新授权");
        return phone;
    }

    /** 键内仅接受结算使用的已知格式, 不接受号码或客户端路径. */
    private String redisKey(long userId, String requestKey, String grant) {
        if (requestKey == null || !requestKey.matches("[A-Za-z0-9_-]{16,80}")
                || grant == null || !grant.matches("[0-9a-f-]{36}")) {
            throw new IllegalArgumentException("请先取得本次购买的微信手机号授权");
        }
        return "caratcraft:purchase-phone:" + userId + ":" + requestKey + ":" + grant;
    }
}
