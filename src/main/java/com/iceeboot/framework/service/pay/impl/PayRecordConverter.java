package com.iceeboot.framework.service.pay.impl;

import com.iceeboot.framework.entity.pay.PayRecordDO;
import com.iceeboot.framework.vo.pay.PayRecordVO;
import org.springframework.beans.BeanUtils;

import java.math.BigDecimal;

/** 只转换查询结果，不在逐行转换时发起数据库访问。 */
final class PayRecordConverter {
    private PayRecordConverter() {}

    static PayRecordVO toView(PayRecordDO row, Long viewer, String username, String configName) {
        var vo = new PayRecordVO();
        BeanUtils.copyProperties(row, vo);
        if (row.getPayType() != null) {
            vo.setPayTypeName(switch (row.getPayType()) {
                case 1 -> "微信支付";
                case 2 -> "支付宝支付";
                case 3 -> "网银支付";
                default -> "未知";
            });
        }
        if (row.getPayStatus() != null) {
            vo.setPayStatusName(switch (row.getPayStatus()) {
                case 1 -> "支付中";
                case 2 -> "支付成功";
                case 3 -> "支付失败";
                case 4 -> "退款";
                default -> "未知";
            });
        }
        if (row.getPayAmount() != null) vo.setPayAmountYuan(BigDecimal.valueOf(row.getPayAmount(), 2).toPlainString());
        vo.setConfigName(configName);
        vo.setUserId(viewer);
        vo.setUsername(username);
        return vo;
    }
}
