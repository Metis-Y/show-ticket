package com.showticket.controller;


import cn.hutool.core.bean.BeanUtil;
import com.showticket.dto.LoginFormDTO;
import com.showticket.dto.Result;
import com.showticket.dto.UserDTO;
import com.showticket.entity.User;
import com.showticket.entity.UserInfo;
import com.showticket.service.IUserInfoService;
import com.showticket.service.IUserService;
import com.showticket.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;

/**
 * <p>
 * 前端控制器
 * </p>
 *
 * @author show-ticket
 * @since 2026-01-01
 */
@Slf4j
@RestController
@RequestMapping("/user")
public class UserController {

    @Resource
    private IUserService userService;

    @Resource
    private IUserInfoService userInfoService;

    /**
     * 发送手机验证码
     */
    @PostMapping("code")
    public Result sendCode(@RequestParam("phone") String phone, HttpServletRequest request) {
        //发送短信验证码并保存验证码，clientIp 用于发送频率限流
        return userService.sendCode(phone, getClientIp(request));
    }

    /**
     * 取真实客户端 IP：经过 nginx 反代时优先用 X-Real-IP
     */
    private String getClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Real-IP");
        if (ip == null || ip.isBlank()) {
            ip = request.getHeader("X-Forwarded-For");
        }
        if (ip == null || ip.isBlank()) {
            ip = request.getRemoteAddr();
        }
        return ip.split(",")[0].trim();
    }

    /**
     * 登录功能
     * @param loginForm 登录参数，包含手机号、验证码；或者手机号、密码
     */
    @PostMapping("/login")
    public Result login(@RequestBody LoginFormDTO loginForm){
        //登录功能
        return userService.login(loginForm);
    }

    /**
     * 登出：注销 refresh token（access 短命自然过期）
     */
    @PostMapping("/logout")
    public Result logout(@RequestParam("refreshToken") String refreshToken){
        return userService.logout(refreshToken);
    }

    /**
     * 刷新：用 refresh token 换新 access token（access 过期时前端自动调用，无感续期）
     */
    @PostMapping("/refresh")
    public Result refresh(@RequestParam("refreshToken") String refreshToken){
        return userService.refresh(refreshToken);
    }

    @GetMapping("/me")
    public Result me(){
        // TODO 获取当前登录的用户并返回
        UserDTO user=UserHolder.getUser();

        return Result.ok(user);
    }

    @GetMapping("/permissions")
    public Result permissions(Authentication authentication) {
        return Result.ok(authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).sorted().toList());
    }

    @GetMapping("/info/{id}")
    @PreAuthorize("hasAuthority('account:use')")
    public Result info(@PathVariable("id") Long userId){
        // 查询详情
        UserInfo info = userInfoService.getById(userId);
        if (info == null) {
            // 没有详情，应该是第一次查看详情
            return Result.ok();
        }
        info.setCreateTime(null);
        info.setUpdateTime(null);
        // 返回
        return Result.ok(info);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('account:use')")
    public Result queryUserById(@PathVariable("id") Long userId) {//查询详情
        User user = userService.getById(userId);
        if (user == null) {
            return Result.ok();
        }

        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);//返回
        return Result.ok(userDTO);

    }

    //签到
    @PostMapping("/sign")
    @PreAuthorize("hasAuthority('account:use')")
    public Result sign() {
        return userService.sign();

    }

    @GetMapping("/sign/count")
    @PreAuthorize("hasAuthority('account:use')")
    public Result signCount() {
        return userService.signCount();
    }
}
