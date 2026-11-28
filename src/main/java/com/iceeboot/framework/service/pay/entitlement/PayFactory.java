package com.iceeboot.framework.service.pay.entitlement;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 按已保存的订单策略编码选择付款成功后的权益处理器。 */
@Component
public class PayFactory {
    private final Map<String, PayService> strategies;

    public PayFactory(List<PayService> strategies) {
        this.strategies = strategies.stream()
                .collect(Collectors.toUnmodifiableMap(PayService::getStrategyCode, Function.identity()));
    }

    public PayService getStrategy(String payCode) {
        if (!StringUtils.hasText(payCode)) {
            throw new IceeBootException(ResponseMessage.Pay.STRATEGY_CODE_REQUIRED);
        }
        PayService strategy = strategies.get(payCode);
        if (strategy == null) {
            throw new IceeBootException(ResponseMessage.Pay.STRATEGY_UNSUPPORTED.formatted(payCode));
        }
        return strategy;
    }

    public Set<String> getAllStrategyCodes() {
        return strategies.keySet();
    }

    public boolean hasStrategy(String payCode) {
        return payCode != null && strategies.containsKey(payCode);
    }

    public PayService getDefaultStrategy() {
        return getStrategy("SPA_MEMBER");
    }
}
