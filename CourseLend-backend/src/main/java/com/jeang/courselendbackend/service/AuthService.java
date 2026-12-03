package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jeang.courselendbackend.common.BizException;
import com.jeang.courselendbackend.common.ResultCode;
import com.jeang.courselendbackend.dto.LoginRequest;
import com.jeang.courselendbackend.entity.SysUser;
import com.jeang.courselendbackend.mapper.SysUserMapper;
import com.jeang.courselendbackend.security.JwtService;
import com.jeang.courselendbackend.security.UserPrincipal;
import com.jeang.courselendbackend.vo.LoginVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public LoginVO login(LoginRequest request) {
        SysUser user = sysUserMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, request.getUsername()));
        if (user == null || !passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new BizException(ResultCode.UNAUTHORIZED, "用户名或密码错误");
        }
        UserPrincipal principal = new UserPrincipal(user.getId(), user.getUsername(), user.getRole());
        return new LoginVO(jwtService.create(principal), user.getId(), user.getUsername(), user.getRole());
    }

    public SysUser getById(Long id) {
        SysUser user = sysUserMapper.selectById(id);
        if (user == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        user.setPasswordHash(null);
        return user;
    }
}
