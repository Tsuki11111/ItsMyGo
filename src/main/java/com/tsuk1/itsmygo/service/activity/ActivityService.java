package com.tsuk1.itsmygo.service.activity;

import com.tsuk1.itsmygo.pojo.vo.activity.ActivityPublicView;

import java.util.List;

/** 顾客端活动中心 */
public interface ActivityService {

    List<ActivityPublicView> list();

    ActivityPublicView detail(Long activityId);
}
