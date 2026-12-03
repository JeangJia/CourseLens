package com.jeang.courselendbackend.config;

import com.jeang.courselendbackend.security.AuthInterceptor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.File;
import java.nio.file.Paths;

/**
 *  - 上传目录映射为 /files/**，供前端播放器直接读取
 *  - /api/** 统一走 JWT 拦截器，登录与健康检查放行
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final CourseLendProperties properties;
    private final AuthInterceptor authInterceptor;

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        File dir = Paths.get(properties.getUploadDir()).toAbsolutePath().normalize().toFile();
        if (!dir.exists() && dir.mkdirs()) {
            log.info("已创建上传目录: {}", dir.getAbsolutePath());
        }
        registry.addResourceHandler("/files/**")
                .addResourceLocations("file:" + dir.getAbsolutePath() + File.separator);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns("/api/auth/login", "/api/system/health");
    }
}
