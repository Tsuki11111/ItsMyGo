package com.tsuk1.itsmygo.service.auth;

import com.tsuk1.itsmygo.pojo.dto.auth.LoginRequest;
import com.tsuk1.itsmygo.pojo.dto.auth.LoginResponse;
import com.tsuk1.itsmygo.pojo.dto.auth.RegisterRequest;
import com.tsuk1.itsmygo.pojo.dto.auth.SmsCodeRequest;
import com.tsuk1.itsmygo.pojo.vo.auth.SmsCodeView;
import com.tsuk1.itsmygo.pojo.dto.auth.SmsLoginRequest;

public interface AuthService {

    /** 注册并直接签发 token */
    LoginResponse register(RegisterRequest request);

    LoginResponse login(LoginRequest request);

    /** 发送短信验证码（演示模式：响应回显验证码本身） */
    SmsCodeView sendSmsCode(SmsCodeRequest request);

    /** 手机号 + 验证码登录；手机号未注册时自动创建顾客账号 */
    LoginResponse smsLogin(SmsLoginRequest request);
}
