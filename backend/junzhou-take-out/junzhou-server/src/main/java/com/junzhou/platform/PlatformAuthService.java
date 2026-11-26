package com.junzhou.platform;

import com.junzhou.dto.EmployeeLoginDTO;
import com.junzhou.vo.EmployeeLoginVO;
import lombok.Data;

public interface PlatformAuthService {
    /** 识别平台账号并校验密码，成功后签发平台会话。 */
    EmployeeLoginVO loginIfPlatform(EmployeeLoginDTO input);

    /** 校验平台会话令牌并返回管理员编号。 */
    Long authenticate(String token);

    /** 读取当前平台管理员的资料。 */
    EmployeeLoginVO me();

    /** 注销指定的平台会话。 */
    void logout(String token);

    /** 验证旧密码并更换平台管理员凭据。 */
    void changePassword(PasswordChange input);

    @Data
    class PasswordChange {
        private String oldPassword;
        private String newPassword;

        /** 输出脱敏文本，避免日志包含新旧密码。 */
        @Override
        public String toString() {
            return "PasswordChange[REDACTED]";
        }
    }
}
