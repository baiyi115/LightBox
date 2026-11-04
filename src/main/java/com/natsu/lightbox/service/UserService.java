package com.natsu.lightbox.service;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.ChangePasswordRequest;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.security.UserTokenRevocationRegistry;
import com.natsu.lightbox.vo.UserProfileResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final UserTokenRevocationRegistry tokenRevocationRegistry;

    public UserService(
            UserMapper userMapper,
            PasswordEncoder passwordEncoder,
            UserTokenRevocationRegistry tokenRevocationRegistry) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.tokenRevocationRegistry = tokenRevocationRegistry;
    }

    public UserProfileResponse getCurrentUser() {
        LoginUser loginUser = SecurityUtils.getLoginUser();
        return UserProfileResponse.builder()
                .id(loginUser.getUserId())
                .username(loginUser.getUsername())
                .email(loginUser.getEmail())
                .role(loginUser.getRole().name())
                .accountType(loginUser.getAccountType().name())
                .build();
    }

    @Transactional(rollbackFor = Exception.class)
    public void changePassword(ChangePasswordRequest request) {
        LoginUser loginUser = SecurityUtils.getLoginUser();
        UserEntity user = userMapper.selectById(loginUser.getUserId());
        if (user == null || !passwordEncoder.matches(request.getCurrentPassword(), user.getPassword())) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "Current password is incorrect");
        }
        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userMapper.updateById(user);
        // Tokens issued before this moment (e.g. a stolen one on another device)
        // stop passing authentication even though their jti was never blacklisted.
        tokenRevocationRegistry.revokeTokensIssuedBefore(loginUser.getUserId());
    }
}
