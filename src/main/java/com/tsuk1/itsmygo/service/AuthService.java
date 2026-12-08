package com.tsuk1.itsmygo.service;

import com.tsuk1.itsmygo.dto.LoginRequest;
import com.tsuk1.itsmygo.dto.LoginResponse;
import com.tsuk1.itsmygo.dto.RegisterRequest;
import com.tsuk1.itsmygo.dto.SmsCodeRequest;
import com.tsuk1.itsmygo.dto.SmsCodeView;
import com.tsuk1.itsmygo.dto.SmsLoginRequest;

public interface AuthService {

    /** 注册并直接签发 token */
    LoginResponse register(RegisterRequest request);

    LoginResponse login(LoginRequest request);

    /** 发送短信验证码（演示模式：响应回显验证码本身） */
    SmsCodeView sendSmsCode(SmsCodeRequest request);

    /** 手机号 + 验证码登录；手机号未注册时自动创建顾客账号 */
    LoginResponse smsLogin(SmsLoginRequest request);
}
