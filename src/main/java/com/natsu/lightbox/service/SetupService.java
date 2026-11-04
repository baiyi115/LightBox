package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.SetupAdminRequest;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.SiteConfigMapper;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.security.UserRole;
import com.natsu.lightbox.security.UserStatus;
import com.natsu.lightbox.vo.UserProfileResponse;
import java.time.LocalDateTime;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SetupService {

    private static final long SITE_CONFIG_ID = 1L;

    private final UserMapper userMapper;
    private final SiteConfigMapper siteConfigMapper;
    private final PasswordEncoder passwordEncoder;

    public SetupService(UserMapper userMapper, SiteConfigMapper siteConfigMapper, PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.siteConfigMapper = siteConfigMapper;
        this.passwordEncoder = passwordEncoder;
    }

    public boolean needsSetup() {
        return countAdmins() == 0;
    }

    @Transactional(rollbackFor = Exception.class)
    public UserProfileResponse initializeAdmin(SetupAdminRequest request) {
        if (siteConfigMapper.lockById(SITE_CONFIG_ID) == null) {
            throw new BusinessException(ResultCode.INTERNAL_SERVER_ERROR, "Site config not initialized");
        }
        if (countAdmins() > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "System already initialized");
        }
        if (userMapper.selectCount(
                        new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, request.getUsername()))
                > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "Username already exists");
        }
        if (userMapper.selectCount(new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getEmail, request.getEmail()))
                > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "Email already exists");
        }

        UserEntity admin = new UserEntity();
        admin.setUsername(request.getUsername().trim());
        admin.setPassword(passwordEncoder.encode(request.getPassword()));
        admin.setEmail(request.getEmail().trim());
        admin.setRole(UserRole.ADMIN.name());
        admin.setAccountType(UserAccountType.NORMAL.name());
        admin.setStatus(UserStatus.ACTIVE.name());
        admin.setCreatedAt(LocalDateTime.now());
        userMapper.insert(admin);

        return UserProfileResponse.builder()
                .id(admin.getId())
                .username(admin.getUsername())
                .email(admin.getEmail())
                .role(admin.getRole())
                .accountType(admin.getAccountType())
                .build();
    }

    private long countAdmins() {
        return userMapper.selectCount(
                new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getRole, UserRole.ADMIN.name()));
    }
}
