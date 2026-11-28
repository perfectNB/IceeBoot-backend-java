package com.iceeboot.config.pay;

import com.iceeboot.framework.mapper.pay.PayTermsMapper;
import com.iceeboot.framework.service.pay.entitlement.MemberEntitlementService;
import com.iceeboot.framework.service.pay.entitlement.PayService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 现有订单使用的会员权益编码。业务模块可注册自己的 PayService。 */
@Configuration(proxyBeanMethods = false)
public class MemberEntitlementConfig {
    @Bean
    public PayService essentialOilMembership(PayTermsMapper mapper) {
        return new MemberEntitlementService("ESSENTIAL_OIL_MEMBER", "精油会员", mapper);
    }

    @Bean
    public PayService mmkMembership(PayTermsMapper mapper) {
        return new MemberEntitlementService("MMK_MEMBER", "MMK会员", mapper);
    }

    @Bean
    public PayService entryMembership(PayTermsMapper mapper) {
        return new MemberEntitlementService("NINETY_EIGHT_MEMBER", "98会员（入门级会员）", mapper);
    }

    @Bean
    public PayService scrubMembership(PayTermsMapper mapper) {
        return new MemberEntitlementService("SCRUB_MEMBER", "搓背会员", mapper);
    }

    @Bean
    public PayService spaMembership(PayTermsMapper mapper) {
        return new MemberEntitlementService("SPA_MEMBER", "SPA会员", mapper);
    }
}
