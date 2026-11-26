package com.junzhou.service;

import jakarta.servlet.http.HttpSession;
import java.awt.*;

public interface LoginCaptchaService {
    /** 生成登录验证码图片并将答案写入当前会话。 */
    String create(HttpSession session);

    /** 校验并消费当前会话中的一次性验证码。 */
    void verify(HttpSession session, String answer);
}
