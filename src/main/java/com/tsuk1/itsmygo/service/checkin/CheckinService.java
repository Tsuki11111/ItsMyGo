package com.tsuk1.itsmygo.service.checkin;

import com.tsuk1.itsmygo.pojo.vo.checkin.CheckinOverviewView;

/** 签到：每日签到、招财树能量与宝箱领取 */
public interface CheckinService {

    /** 本月签到总览：已签日期、能量、宝箱状态 */
    CheckinOverviewView overview(Long userId);

    /** 今天签到一次；重复签到报错 */
    CheckinOverviewView sign(Long userId);

    /** 开启宝箱：校验能量与本月是否已领，发奖后返回最新总览 */
    CheckinOverviewView openChest(Long userId, Long chestId);
}
