package com.junzhou.config;

import com.junzhou.interceptor.JwtTokenAdminInterceptor;
import com.junzhou.interceptor.JwtTokenUserInterceptor;
import com.junzhou.interceptor.RequestScopeInterceptor;
import com.junzhou.json.JacksonObjectMapper;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * 配置类，注册web层相关组件
 */
@Configuration
@Slf4j
public class WebMvcConfiguration implements WebMvcConfigurer {

    @Autowired
    private JwtTokenAdminInterceptor jwtTokenAdminInterceptor;

    @Autowired
    private JwtTokenUserInterceptor jwtTokenUserInterceptor;

    @Autowired
    private RequestScopeInterceptor requestScopeInterceptor;

    @Autowired private com.junzhou.interceptor.RbacInterceptor rbacInterceptor;
    @Autowired(required = false) private com.junzhou.platform.PlatformAuthInterceptor platformAuthInterceptor;

    /**
     * 注册自定义拦截器
     *
     * @param registry
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        log.info("开始注册自定义拦截器...");
        if (platformAuthInterceptor != null) registry.addInterceptor(platformAuthInterceptor).addPathPatterns("/platform/**");
        registry.addInterceptor(jwtTokenAdminInterceptor)
                .addPathPatterns("/admin/**")
                .excludePathPatterns("/admin/employee/login", "/admin/employee/captcha");
        registry.addInterceptor(jwtTokenUserInterceptor)
                .addPathPatterns("/user/shoppingCart/**", "/user/order/**", "/user/addressBook/**", "/user/dining/**", "/user/me", "/user/me/**", "/user/member/**");
        registry.addInterceptor(requestScopeInterceptor)
                .addPathPatterns("/admin/**", "/user/**")
                .excludePathPatterns("/admin/employee/login", "/admin/employee/captcha", "/user/user/login");
        registry.addInterceptor(rbacInterceptor).addPathPatterns("/admin/**").excludePathPatterns("/admin/employee/login", "/admin/employee/captcha");
    }

    @Bean
    public OpenAPI junzhouOpenApi() {
        return new OpenAPI().info(new Info()
                .title("均州点餐餐饮系统接口文档")
                .version("2.0")
                .description("多租户 SaaS 餐饮平台管理端与用户端接口"));
    }

    @Override
    public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        for (HttpMessageConverter<?> converter : converters) {
            if (converter instanceof MappingJackson2HttpMessageConverter jackson) {
                jackson.setObjectMapper(new JacksonObjectMapper());
            }
        }
    }
}
