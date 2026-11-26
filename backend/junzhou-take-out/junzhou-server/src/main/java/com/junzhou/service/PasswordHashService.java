package com.junzhou.service;

/** 员工密码的存储格式、验证以及存量记录升级策略。 */
public interface PasswordHashService {
    /** 生成可存储的密码哈希。 */
    String encode(String password);
    /** 验证输入密码是否匹配已存储的凭据。 */
    boolean matches(String password, String storedHash);
    /** 判断已存储的密码凭据是否需要升级。 */
    boolean needsUpgrade(String storedHash);
}
