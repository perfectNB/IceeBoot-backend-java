/**
 * 支付记录服务实现类
 * 
 * @author CodeIcee
 * @date 2025-11-19
 */
package com.iceeboot.framework.service.pay.impl;

import com.iceeboot.common.constant.ApplicationConstants;
import com.iceeboot.framework.enums.pay.PaymentChannel;
import com.iceeboot.framework.mapper.pay.PayTermsMapper;
import com.iceeboot.common.service.pay.client.OfficialPayClient;
import com.iceeboot.common.service.pay.client.VerifiedPayment;
import com.iceeboot.common.constant.PaymentBusinessStatuses;
import com.iceeboot.common.constant.PaymentBusinessTypes;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.iceeboot.common.constant.CacheConstants;
import com.iceeboot.common.core.domain.PageResult;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.service.pay.client.YunGouCashierPayRequest;
import com.iceeboot.common.service.pay.client.YunGouPayClient;
import com.iceeboot.common.service.pay.factory.PayFactory;
import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.framework.entity.pay.PayConfigDO;
import com.iceeboot.framework.entity.pay.PayRecordDO;
import com.iceeboot.framework.mapper.pay.PayRecordMapper;
import com.iceeboot.framework.query.pay.PayRecordQuery;
import com.iceeboot.framework.service.pay.IPayConfigService;
import com.iceeboot.framework.service.pay.IPayRecordService;
import com.iceeboot.framework.service.system.ISysUserService;
import com.iceeboot.framework.vo.pay.PayRecordVO;
import com.iceeboot.framework.entity.system.UserDO;
import com.yungouos.pay.util.PaySignUtil;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.annotation.Propagation;

/**
 * 支付记录服务实现类
 * 
 * @author CodeIcee
 * @date 2025-11-19
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class PayRecordServiceImpl extends ServiceImpl<PayRecordMapper, PayRecordDO> implements IPayRecordService {

    @Value("${YunGouOS.key}")
    private String key;

    @Value("${YunGouOS.mchId}")
    private String mchId;

    @Value("${YunGouOS.notifyUrl}")
    private String notifyUrl;

    private final IPayConfigService paymentConfigService;

    private final RedisTemplate<String, Object> redisTemplate;

    private final PayFactory strategyFactory;

    private final ISysUserService sysUserService;

    private final YunGouPayClient yunGouPayClient;

    private final PayTermsMapper terms;
    private final PaymentOrderWriter orderWriter;
    private final List<OfficialPayClient> officialClients;

    /** 支付方式：微信 */
    private static final Integer PAY_TYPE_WECHAT = 1;
    
    /** 支付状态：支付中 */
    private static final Integer PAY_STATUS_PAYING = 1;
    
    /** 支付状态：支付成功 */
    private static final Integer PAY_STATUS_SUCCESS = 2;
    
    /** 支付状态：支付失败 */
    private static final Integer PAY_STATUS_FAILED = 3;
    
    /** 支付状态：退款 */
    private static final Integer PAY_STATUS_REFUND = 4;

    /** YunGouOS 回调成功响应体 */
    private static final String CALLBACK_SUCCESS_RESPONSE = "SUCCESS";

    @Override
    public PageResult<PayRecordVO> getPayRecordPage(PayRecordQuery query) {
        Long userId = TokenUtils.getCurrentUserId();
        if (userId==null){
            throw new IceeBootException("没有userId");
        }
        // 构建查询条件
        LambdaQueryWrapper<PayRecordDO> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StringUtils.hasText(query.getOutTradeNo()), PayRecordDO::getOutTradeNo, query.getOutTradeNo())
                .and(scope -> scope.eq(PayRecordDO::getUserId, userId)
                        .or(legacy -> legacy.isNull(PayRecordDO::getUserId).eq(PayRecordDO::getCreateBy, userId)))
                .eq(query.getPayType() != null, PayRecordDO::getPayType, query.getPayType())
                .eq(query.getPayStatus() != null, PayRecordDO::getPayStatus, query.getPayStatus())
                .eq(query.getConfigId() != null, PayRecordDO::getConfigId, query.getConfigId())
                .eq(StringUtils.hasText(query.getApplicationCode()), PayRecordDO::getApplicationCode, query.getApplicationCode())
                .eq(StringUtils.hasText(query.getBusinessType()), PayRecordDO::getBusinessType, query.getBusinessType())
                .eq(StringUtils.hasText(query.getBusinessStatus()), PayRecordDO::getBusinessStatus, query.getBusinessStatus())
                .ge(query.getStartTime() != null, PayRecordDO::getCreateTime, query.getStartTime())
                .le(query.getEndTime() != null, PayRecordDO::getCreateTime, query.getEndTime())
                .orderByDesc(PayRecordDO::getCreateTime, PayRecordDO::getId);

        // 分页查询
        IPage<PayRecordDO> page = new Page<>(query.getPageNum(), query.getPageSize());
        IPage<PayRecordDO> result = this.page(page, wrapper);

        List<PayRecordVO> voList = toViews(result.getRecords(), userId);
        return new PageResult<>(voList, result.getTotal(), (long) query.getPageNum(), (long) query.getPageSize());
    }

    @Override
//    @DataPermission
    public PayRecordVO getPayRecordById(Long id) {
        log.info("根据ID获取支付记录详情，ID：{}", id);
        PayRecordDO payRecord = this.getById(id);
        Long viewer = TokenUtils.getCurrentUserId();
        if (viewer == null || payRecord == null || !(viewer.equals(payRecord.getUserId())
                || (payRecord.getUserId() == null && viewer.toString().equals(payRecord.getCreateBy())))) {
            throw new IceeBootException("支付记录不存在");
        }

        PayRecordVO detail = toViews(List.of(payRecord), viewer).getFirst();
        detail.setEntitlementCode(resolvePayCode(payRecord));
        detail.setLegacyGrantMissing(needsLegacyGrant(payRecord, detail.getEntitlementCode()));
        return detail;
    }

    @Override
    public PayRecordDO getPayRecordByOutTradeNo(String outTradeNo) {
        return this.getOne(
                new LambdaQueryWrapper<PayRecordDO>()
                        .eq(PayRecordDO::getOutTradeNo, outTradeNo)
        );
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public String createPaymentQR(Long configId) {
        return createPaymentQR(configId, PaymentChannel.YUNGOUOS);
    }

    @Override
    public List<PaymentChannel> enabledChannels() {
        var channels = new java.util.ArrayList<PaymentChannel>();
        if (StringUtils.hasText(key) && StringUtils.hasText(mchId)) {
            channels.add(PaymentChannel.YUNGOUOS);
        }
        officialClients.forEach(client -> channels.add(client.channel()));
        return List.copyOf(channels);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public String createPaymentQR(Long configId, PaymentChannel channel) {
        log.info("创建支付二维码，配置ID：{}", configId);
        
        // 获取当前用户ID
        Long userId = TokenUtils.getCurrentUserId();
        if (userId == null) throw new IceeBootException("请先登录");
        
        // 防止频繁请求
        String redisKey = CacheConstants.Pay.QR_LIMIT + userId;
        if (!Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(redisKey, "1", 5, TimeUnit.SECONDS))) {
            throw new IceeBootException("请稍后再创建支付订单");
        }

        // 获取支付配置
        PayConfigDO config = paymentConfigService.getById(configId);
        if (config == null) {
            throw new IceeBootException("不存在该支付配置");
        }

        if (config.getStatus() != null && !"active".equals(config.getStatus())) {
            throw new IceeBootException("该支付配置已停用");
        }
        if (!strategyFactory.hasStrategy(config.getPayCode())) {
            throw new IceeBootException("支付配置缺少有效的权益策略");
        }
        // 生成商户订单号
        String outTradeNo = cn.hutool.core.util.IdUtil.getSnowflakeNextIdStr();

        // 创建支付记录
        PayRecordDO payRecord = new PayRecordDO()
                .setOutTradeNo(outTradeNo)
                .setUserId(userId)
                .setApplicationCode(ApplicationConstants.PLATFORM)
                .setBusinessType(PaymentBusinessTypes.PAY_CONFIG)
                .setBusinessStatus(PaymentBusinessStatuses.PENDING)
                .setBusinessRetryCount(0)
                .setOrderName(config.getConfigName())
                .setPayType(channel == PaymentChannel.ALIPAY ? 2 : PAY_TYPE_WECHAT)
                .setConfigId(configId)
                .setPayAmount(config.getAmount())
                .setPayStatus(PAY_STATUS_PAYING);

        OfficialPayClient client = channel == PaymentChannel.YUNGOUOS ? null : officialClients.stream()
                .filter(c -> c.channel() == channel).findFirst()
                .orElseThrow(() -> new IceeBootException("支付渠道未启用"));
        // 订单与权益一起提交，确保渠道发出同步回调时已经能查到订单。
        orderWriter.create(payRecord, channel, config.getPayCode());
        try {
            if (client != null) {
                return requireQr(client.prepay(outTradeNo, config.getConfigName(), config.getAmount()));
            }
            // 金额单位转换：分转元，YunGouOS需要元单位（String类型）
            BigDecimal amountYuan = new BigDecimal(config.getAmount())
                    .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
            String amount = amountYuan.toString();

            // 使用收银台支付（cashierPay）
            String qrCodeUrl = yunGouPayClient.cashierPay(YunGouCashierPayRequest.builder()
                    .outTradeNo(outTradeNo)
                    .totalFee(amount)
                    .mchId(mchId)
                    .body(config.getConfigName())
                    .attach(ApplicationConstants.PLATFORM)
                    .notifyUrl(notifyUrl)
                    .key(key)
                    .build());

            return requireQr(qrCodeUrl);
        } catch (Exception failure) {
            // 网络超时无法判断渠道是否已受理。保留支付中状态，允许后续已验签通知确认。
            log.warn("支付预下单未确认，订单号={}，渠道={}，异常类型={}", outTradeNo, channel, failure.getClass().getSimpleName());
            throw new IceeBootException("生成支付二维码失败，请先核对订单状态");
        }
    }

    private String requireQr(String qr) {
        if (!StringUtils.hasText(qr)) throw new IceeBootException("支付渠道未返回二维码");
        return qr;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String handlePaymentCallback(HttpServletRequest request) {
        log.info("接收支付回调");

        try {
            // 验证签名
            boolean flag = verifyNotifySign(request);
            if (!flag) {
                log.error("支付回调签名验证失败");
                return "fail";
            }

            log.info("支付回调签名验证成功");

            // 获取回调参数
            String code = request.getParameter("code");
            String outTradeNo = request.getParameter("outTradeNo");
            String orderNo = request.getParameter("orderNo");
            String payNo = request.getParameter("payNo");
            String money = request.getParameter("money");
            String callbackMchId = request.getParameter("mchId");
            String tradeNo = StringUtils.hasText(payNo) ? payNo : orderNo;

            // YunGouOS 官方回调：code = 1 表示支付成功
            if (!"1".equals(code)) {
                log.warn("支付回调 - 支付未成功，订单号：{}，code：{}", outTradeNo, code);
                return "fail";
            }
            if (!StringUtils.hasText(outTradeNo)) {
                log.error("支付回调 - 缺少商户订单号");
                return "fail";
            }
            if (!StringUtils.hasText(tradeNo)) {
                log.error("支付回调 - 缺少平台订单号，订单号：{}", outTradeNo);
                return "fail";
            }
            if (!StringUtils.hasText(callbackMchId) || !mchId.equals(callbackMchId)) {
                log.error("支付回调 - 商户号不匹配，订单号：{}", outTradeNo);
                return "fail";
            }

            // 查询支付记录
            PayRecordDO payRecord = getPayRecordByOutTradeNo(outTradeNo);
            if (payRecord == null) {
                log.error("支付回调 - 支付记录不存在，订单号：{}", outTradeNo);
                return "fail";
            }

            if (orderChannel(payRecord) != PaymentChannel.YUNGOUOS) return "fail";

            // 校验回调金额与本地订单金额一致
            if (!isValidCallbackAmount(money, payRecord)) {
                log.error("支付回调 - 金额校验失败，订单号：{}，回调金额：{}，订单金额：{}",
                        outTradeNo, money, resolveExpectedAmountYuan(payRecord));
                return "fail";
            }

            // 检查订单状态，避免重复处理
            if (PAY_STATUS_SUCCESS.equals(payRecord.getPayStatus())) {
                if (StringUtils.hasText(payRecord.getTradeNo()) && !tradeNo.equals(payRecord.getTradeNo())) return "fail";
                processPaymentBusiness(payRecord);
                return CALLBACK_SUCCESS_RESPONSE;
            }

            Integer payAmountFen = resolvePayAmountFen(payRecord);
            if (payAmountFen == null) {
                log.error("支付回调 - 无法计算pay_amount，订单号：{}，payAmount：{}，amount：{}",
                        outTradeNo, payRecord.getPayAmount(), payRecord.getAmount());
                return "fail";
            }

            // 原子更新：仅“支付中”订单可更新成功，避免并发回调重复执行业务逻辑
            int affected = baseMapper.updateToSuccessIfPaying(
                    outTradeNo, tradeNo, payAmountFen, PAY_STATUS_SUCCESS, PAY_STATUS_PAYING);

            if (affected == 1) {
                payRecord.setTradeNo(tradeNo);
                payRecord.setPayAmount(payAmountFen);
                payRecord.setPayStatus(PAY_STATUS_SUCCESS);
                log.info("支付回调 - 订单支付成功，订单号：{}", outTradeNo);

                processPaymentBusiness(payRecord);
                
                return CALLBACK_SUCCESS_RESPONSE;
            }

            // 可能是并发回调已由其他线程更新为成功，按幂等返回 success
            PayRecordDO latestRecord = baseMapper.selectByOutTradeNoForUpdate(outTradeNo);
            if (latestRecord != null && PAY_STATUS_SUCCESS.equals(latestRecord.getPayStatus())
                    && tradeNo.equals(latestRecord.getTradeNo())) {
                log.info("支付回调 - 并发幂等命中，订单已处理成功，订单号：{}", outTradeNo);
                return CALLBACK_SUCCESS_RESPONSE;
            }

            log.error("支付回调 - 订单状态异常，订单号：{}，当前状态：{}",
                    outTradeNo, latestRecord == null ? null : latestRecord.getPayStatus());
            return "fail";

        } catch (Exception e) {
            log.error("支付回调处理异常：{}", e.getClass().getSimpleName());
            return "fail";
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean retryPaymentBusiness(Long payRecordId) {
        if (payRecordId == null) {
            return false;
        }
        PayRecordDO payRecord = this.getById(payRecordId);
        if (payRecord == null || !PAY_STATUS_SUCCESS.equals(payRecord.getPayStatus())) {
            return false;
        }
        if (PaymentBusinessStatuses.SUCCESS.equals(payRecord.getBusinessStatus())) {
            if (needsLegacyGrant(payRecord, resolvePayCode(payRecord))) executePaymentStrategy(payRecord);
            return true;
        }
        return processPaymentBusiness(payRecord);
    }

    private boolean needsLegacyGrant(PayRecordDO order, String code) {
        return PAY_STATUS_SUCCESS.equals(order.getPayStatus()) && PaymentBusinessStatuses.SUCCESS.equals(order.getBusinessStatus())
                && strategyFactory.hasStrategy(code) && terms.channel(order.getId()) == null && terms.countGrants(order.getId()) == 0;
    }

    private boolean processPaymentBusiness(PayRecordDO payRecord) {
        if (PaymentBusinessStatuses.SUCCESS.equals(payRecord.getBusinessStatus())) {
            return true;
        }
        int claimed = baseMapper.claimBusinessProcessing(
                payRecord.getId(),
                PaymentBusinessStatuses.PROCESSING,
                PaymentBusinessStatuses.PENDING,
                PaymentBusinessStatuses.FAILED);
        if (claimed != 1) {
            PayRecordDO latest = this.getById(payRecord.getId());
            return latest != null && PaymentBusinessStatuses.SUCCESS.equals(latest.getBusinessStatus());
        }

        try {
            executePaymentStrategy(payRecord);
            baseMapper.updateBusinessSuccess(payRecord.getId(), PaymentBusinessStatuses.SUCCESS);
            return true;
        } catch (Exception e) {
            baseMapper.updateBusinessFailed(payRecord.getId(), PaymentBusinessStatuses.FAILED, e.getClass().getSimpleName());
            log.error("支付业务处理失败，已进入补偿队列，payRecordId={}, outTradeNo={}, 异常类型={}",
                    payRecord.getId(), payRecord.getOutTradeNo(), e.getClass().getSimpleName());
            return false;
        }
    }

    private PaymentChannel orderChannel(PayRecordDO order) {
        PaymentChannel channel = terms.channel(order.getId());
        return channel == null ? PaymentChannel.YUNGOUOS : channel;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmPayment(PaymentChannel channel, VerifiedPayment payment) {
        if (!StringUtils.hasText(payment.orderNo()) || !StringUtils.hasText(payment.transactionId())) {
            throw new IceeBootException("支付通知缺少订单号");
        }
        PayRecordDO order = baseMapper.selectByOutTradeNoForUpdate(payment.orderNo());
        if (order == null || orderChannel(order) != channel || order.getPayAmount() == null
                || order.getPayAmount() != payment.amountFen()) {
            throw new IceeBootException("支付通知与订单不符");
        }
        if (PAY_STATUS_SUCCESS.equals(order.getPayStatus())) {
            if (!payment.transactionId().equals(order.getTradeNo())) throw new IceeBootException("支付流水不匹配");
        } else {
            int updated = baseMapper.updateToSuccessIfPaying(payment.orderNo(), payment.transactionId(),
                    payment.amountFen(), PAY_STATUS_SUCCESS, PAY_STATUS_PAYING);
            if (updated != 1) throw new IceeBootException("订单状态不支持确认收款");
            order.setPayStatus(PAY_STATUS_SUCCESS).setTradeNo(payment.transactionId());
        }
        processPaymentBusiness(order);
    }

    /**
     * 执行支付策略
     * 根据支付配置的payCode找到对应的策略实现类并执行
     * 
     * @param payRecord 支付记录
     */
    private String resolvePayCode(PayRecordDO payRecord) {
        String payCode = terms.payCode(payRecord.getId());
        if (payCode == null && payRecord.getConfigId() != null) {
            PayConfigDO legacyConfig = paymentConfigService.getById(payRecord.getConfigId());
            if (legacyConfig != null) payCode = legacyConfig.getPayCode();
        }

        return payCode;
    }

    private void executePaymentStrategy(PayRecordDO payRecord) {
        log.info("执行支付策略 - 开始，支付记录ID: {}", payRecord.getId());
        
        String payCode = resolvePayCode(payRecord);
        // 3. 检查策略是否存在
        if (!strategyFactory.hasStrategy(payCode)) {
            throw new IceeBootException("支付策略不存在：" + payCode);
        }
        
        // 4. 获取用户ID
        Long userId = payRecord.getUserId();
        if (userId == null && StrUtil.isNotBlank(payRecord.getCreateBy())) {
            try {
                userId = Long.valueOf(payRecord.getCreateBy());
            } catch (NumberFormatException e) {
                log.error("执行支付策略 - 用户ID格式错误，createBy: {}", payRecord.getCreateBy());
            }
        }
        if (userId == null) {
            throw new IceeBootException("支付订单缺少用户信息");
        }
        
        strategyFactory.getStrategy(payCode).execute(userId, payRecord);
    }

    /** 查询已限定在当前账号，包括旧订单的 createBy 回退。无需加载用户角色、菜单或权限。 */
    private List<PayRecordVO> toViews(List<PayRecordDO> rows, Long viewer) {
        if (rows.isEmpty()) return List.of();
        UserDO user = sysUserService.getOne(new LambdaQueryWrapper<UserDO>()
                .select(UserDO::getUsername).eq(UserDO::getId, viewer));
        var ids = rows.stream().map(PayRecordDO::getConfigId).filter(java.util.Objects::nonNull).distinct().toList();
        var names = new HashMap<Long, String>();
        if (!ids.isEmpty()) {
            paymentConfigService.list(new LambdaQueryWrapper<PayConfigDO>()
                    .select(PayConfigDO::getId, PayConfigDO::getConfigName).in(PayConfigDO::getId, ids))
                    .forEach(config -> names.put(config.getId(), config.getConfigName()));
        }
        return rows.stream().map(row -> PayRecordConverter.toView(row, viewer, user == null ? null : user.getUsername(),
                names.get(row.getConfigId()))).toList();
    }

    /**
     * 校验回调金额与订单金额是否一致（单位：元）
     */
    private boolean isValidCallbackAmount(String callbackMoney, PayRecordDO payRecord) {
        if (!StringUtils.hasText(callbackMoney)) {
            return false;
        }
        BigDecimal expectedAmountYuan = resolveExpectedAmountYuan(payRecord);
        if (expectedAmountYuan == null) {
            return false;
        }
        try {
            BigDecimal callbackAmountYuan = new BigDecimal(callbackMoney);
            return callbackAmountYuan.compareTo(expectedAmountYuan) == 0;
        } catch (Exception e) {
            log.warn("支付回调金额格式错误");
            return false;
        }
    }

    /**
     * 获取订单应付金额（单位：元）
     */
    private BigDecimal resolveExpectedAmountYuan(PayRecordDO payRecord) {
        if (payRecord.getPayAmount() != null) {
            return new BigDecimal(payRecord.getPayAmount())
                    .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        }
        if (payRecord.getAmount() != null) {
            return payRecord.getAmount().setScale(2, RoundingMode.HALF_UP);
        }
        return null;
    }

    /**
     * 解析订单支付金额（单位：分）
     */
    private Integer resolvePayAmountFen(PayRecordDO payRecord) {
        if (payRecord.getPayAmount() != null) {
            return payRecord.getPayAmount();
        }
        BigDecimal expectedAmountYuan = resolveExpectedAmountYuan(payRecord);
        if (expectedAmountYuan == null) {
            return null;
        }
        try {
            return expectedAmountYuan
                    .movePointRight(2)
                    .setScale(0, RoundingMode.HALF_UP)
                    .intValueExact();
        } catch (Exception e) {
            log.warn("支付回调金额转换失败");
            return null;
        }
    }

    /**
     * 兼容 Jakarta Servlet 环境的验签逻辑
     */
    private boolean verifyNotifySign(HttpServletRequest request) {
        String sign = request.getParameter("sign");
        if (!StringUtils.hasText(sign)) {
            log.error("支付回调 - 缺少签名参数sign");
            return false;
        }

        Map<String, Object> params = new HashMap<>();
        params.put("code", request.getParameter("code"));
        params.put("orderNo", request.getParameter("orderNo"));
        params.put("outTradeNo", request.getParameter("outTradeNo"));
        params.put("payNo", request.getParameter("payNo"));
        params.put("money", request.getParameter("money"));
        params.put("mchId", request.getParameter("mchId"));
        String localSign = PaySignUtil.createSign(params, key);

        return sign.equals(localSign);
    }
}
