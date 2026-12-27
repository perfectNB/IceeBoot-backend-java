package com.iceeboot.framework.service.system.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.iceeboot.common.constant.SystemConstants;
import com.iceeboot.framework.entity.system.SocialDO;
import com.iceeboot.framework.mapper.system.SocialMapper;
import com.iceeboot.framework.service.system.ISocialService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 第三方登录接口实现
 *
 * @author CodeIcee
 */
@Service
public class SocialServiceImpl extends ServiceImpl<SocialMapper, SocialDO> implements ISocialService {

    @Override
    public SocialDO getSocialByOpenIdAndPlatform(String openId, Integer platform) {
        return getOne(active().eq(SocialDO::getOpenId, openId).eq(SocialDO::getPlatform, platform));
    }

    @Override
    public SocialDO getSocialByUsernameAndPlatform(String relateUsername, Integer platform) {
        return getOne(active().eq(SocialDO::getUsername, relateUsername).eq(SocialDO::getPlatform, platform));
    }

    @Override
    public List<SocialDO> getSocialListByUsername(String relateUsername) {
        return list(active().eq(SocialDO::getUsername, relateUsername));
    }

    private LambdaQueryWrapper<SocialDO> active() {
        return new LambdaQueryWrapper<SocialDO>().eq(SocialDO::getDelFlag, SystemConstants.DeleteFlag.NOT_DELETED);
    }
}
