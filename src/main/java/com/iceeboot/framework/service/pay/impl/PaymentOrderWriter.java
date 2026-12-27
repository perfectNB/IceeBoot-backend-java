package com.iceeboot.framework.service.pay.impl;

import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.entity.pay.PayRecordDO;
import com.iceeboot.framework.enums.pay.PaymentChannel;
import com.iceeboot.framework.mapper.pay.PayRecordMapper;
import com.iceeboot.framework.mapper.pay.PayTermsMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 本地订单和权益快照必须同时可见，事务中不访问支付渠道。 */
@Service
@RequiredArgsConstructor
public class PaymentOrderWriter {
    private final PayRecordMapper records;
    private final PayTermsMapper terms;

    @Transactional(rollbackFor = Exception.class)
    public void create(PayRecordDO order, PaymentChannel channel, String payCode) {
        if (records.insert(order) != 1) throw new IceeBootException("创建支付订单失败");
        terms.save(order.getId(), channel, payCode);
    }
}
