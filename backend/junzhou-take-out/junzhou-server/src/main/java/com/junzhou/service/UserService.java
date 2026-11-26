package com.junzhou.service;

import com.junzhou.dto.UserLoginDTO;
import com.junzhou.entity.User;
import com.junzhou.result.Result;

public interface UserService {
    /** 使用微信登录凭据读取或创建用户。 */
    User wxLogin(UserLoginDTO userLoginDTO);
}
