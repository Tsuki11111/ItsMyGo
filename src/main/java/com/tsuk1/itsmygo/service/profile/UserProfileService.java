package com.tsuk1.itsmygo.service.profile;

import com.tsuk1.itsmygo.pojo.vo.profile.UserProfileView;

/** 用户画像：规则统计 + 短时缓存，供客服导购使用。 */
public interface UserProfileService {

    UserProfileView profile(long userId);
}
