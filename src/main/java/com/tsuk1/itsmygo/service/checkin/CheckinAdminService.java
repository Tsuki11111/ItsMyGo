package com.tsuk1.itsmygo.service.checkin;

import com.tsuk1.itsmygo.pojo.vo.checkin.CheckinChestAdminView;
import com.tsuk1.itsmygo.pojo.dto.checkin.CheckinChestUpdateRequest;

import java.util.List;

/** 签到宝箱配置（管理端）：全局 5 档，改门槛、启停与奖励组合 */
public interface CheckinAdminService {

    List<CheckinChestAdminView> list();

    CheckinChestAdminView update(Long chestId, CheckinChestUpdateRequest request);
}
