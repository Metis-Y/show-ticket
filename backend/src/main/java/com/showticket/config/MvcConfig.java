package com.showticket.config;

import com.showticket.utils.JwtUtil;
import com.showticket.utils.LoginInterceptor;
import com.showticket.utils.RefreshTokenInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;


/**
 * Web MVC 配置：注册登录相关拦截器
 *
 * 两个拦截器靠 order 决定执行顺序，这点很容易混淆：
 * 1. order=0 RefreshTokenInterceptor 先执行：解析 token、把用户放进 ThreadLocal、给 token 续期，
 *    无论登录与否都放行（它不拦人）；
 * 2. order=1 LoginInterceptor 后执行：只看 ThreadLocal 里有没有用户，没有就返回 401。
 * 所以需要登录的接口不需要自己判定登录态，白名单接口通过 LoginInterceptor 的 excludePathPatterns 跳过。
 */
@Configuration
public class MvcConfig implements WebMvcConfigurer {

    // 拦截器是 new 出来的，不在 IOC 容器里，所以在这里把依赖传进去
    @Autowired
    private StringRedisTemplate stringRedisTemplate;
    @Autowired
    private JwtUtil jwtUtil;
    @Value("${app.auth.mode:jwt}")
    private String authMode;

    @Override
    public void addInterceptors(InterceptorRegistry registry){
        // 后执行：登录拦截（order=1）。下面 excludePathPatterns 里的是允许游客访问的接口
        registry.addInterceptor(new LoginInterceptor())
                    .excludePathPatterns(
                            "/venue/**",
                            "/show/**",
                            "/show-type/**",
                            "/upload/**",
                            "/review/hot",
                            "/user/code",
                            "/user/login",
                            "/user/refresh",
                            "/user/logout",
                            "/favicon.ico"
        ).order(1);


        // 先执行：JWT 验签（order=0），把用户解析进 ThreadLocal；白名单接口不需要 access token
        registry.addInterceptor(new RefreshTokenInterceptor(stringRedisTemplate, jwtUtil, authMode)).addPathPatterns("/**")
                .excludePathPatterns(
                    "/user/code",
                    "/user/login",
                    "/user/refresh",
                    "/user/logout").order(0);
    }
}
