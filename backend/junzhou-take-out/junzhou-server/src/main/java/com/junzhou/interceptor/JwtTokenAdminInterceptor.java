package com.junzhou.interceptor;

import com.junzhou.constant.JwtClaimsConstant;
import com.junzhou.context.BaseContext;
import com.junzhou.context.RequestScope;
import com.junzhou.properties.JwtProperties;
import com.junzhou.utils.JwtUtil;
import com.junzhou.service.AdminSessionService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.dao.DataAccessException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * jwt令牌校验的拦截器
 */
@Component
@Slf4j
public class JwtTokenAdminInterceptor implements HandlerInterceptor {

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private AdminSessionService adminSessionService;

    /**
     * 校验jwt
     *
     * @param request
     * @param response
     * @param handler
     * @return
     * @throws Exception
     */
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        com.junzhou.platform.PlatformContext.clear();
        BaseContext.removeCurrentId();
        RequestScope.clear();
        com.junzhou.security.RbacRequestContext.clear(request);
        request.removeAttribute(AdminSessionService.SESSION_ATTRIBUTE);
        //判断当前拦截到的是Controller的方法还是其他资源
        if (!(handler instanceof HandlerMethod)) {
            //当前拦截到的不是动态方法，直接放行
            return true;
        }

        //1、从请求头中获取令牌
        String token = request.getHeader(jwtProperties.getAdminTokenName());

        //2、校验令牌
        try {
            Claims claims = JwtUtil.parseJWT(jwtProperties.getAdminSecretKey(), token);
            Long empId = Long.valueOf(String.valueOf(claims.get(JwtClaimsConstant.EMP_ID)));
            String sessionId = claims.getId();
            if (sessionId == null || sessionId.isEmpty() || !adminSessionService.isActive(sessionId, empId)) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return false;
            }
            BaseContext.setCurrentId(empId);
            request.setAttribute(AdminSessionService.SESSION_ATTRIBUTE, sessionId);
            log.debug("员工认证通过，employeeId={}", empId);
            //3、通过，放行
            return true;
        } catch (JwtException | IllegalArgumentException ex) {
            //4、不通过，响应401状态码
            response.setStatus(401);
            return false;
        } catch (DataAccessException ex) {
            log.warn("管理端认证存储暂不可用");
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return false;
        }
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        com.junzhou.platform.PlatformContext.clear();
        BaseContext.removeCurrentId();
        RequestScope.clear();
        com.junzhou.security.RbacRequestContext.clear(request);
        request.removeAttribute(AdminSessionService.SESSION_ATTRIBUTE);
    }
}
