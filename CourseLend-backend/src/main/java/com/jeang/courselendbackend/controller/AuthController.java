package com.jeang.courselendbackend.controller;

import com.jeang.courselendbackend.common.Result;
import com.jeang.courselendbackend.dto.LoginRequest;
import com.jeang.courselendbackend.entity.SysUser;
import com.jeang.courselendbackend.security.UserContext;
import com.jeang.courselendbackend.service.AuthService;
import com.jeang.courselendbackend.vo.LoginVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    public Result<LoginVO> login(@Valid @RequestBody LoginRequest request) {
        return Result.ok(authService.login(request));
    }

    @GetMapping("/me")
    public Result<SysUser> me() {
        return Result.ok(authService.getById(UserContext.currentUserId()));
    }
}
