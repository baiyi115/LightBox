package com.natsu.lightbox.security;

import com.natsu.lightbox.entity.UserEntity;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

@Getter
public class LoginUser implements UserDetails {

    private final Long userId;
    private final String username;
    private final String email;
    private final String password;
    private final UserRole role;
    private final UserAccountType accountType;
    private final UserStatus status;
    private final LocalDateTime expiresAt;
    private final AuthTokenType tokenType;
    private final Long actorUserId;
    private final String demoSessionId;
    private final Collection<? extends GrantedAuthority> authorities;

    public LoginUser(UserEntity userEntity) {
        this.userId = userEntity.getId();
        this.username = userEntity.getUsername();
        this.email = userEntity.getEmail();
        this.password = userEntity.getPassword();
        this.role = UserRole.from(userEntity.getRole());
        this.accountType = UserAccountType.from(userEntity.getAccountType());
        this.status = UserStatus.from(userEntity.getStatus());
        this.expiresAt = userEntity.getExpiresAt();
        this.tokenType = AuthTokenType.USER;
        this.actorUserId = userEntity.getId();
        this.demoSessionId = null;
        this.authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    private LoginUser(LoginUser source,
                      AuthTokenType tokenType,
                      Long actorUserId,
                      String demoSessionId) {
        this.userId = source.userId;
        this.username = source.username;
        this.email = source.email;
        this.password = source.password;
        this.role = source.role;
        this.accountType = source.accountType;
        this.status = source.status;
        this.expiresAt = source.expiresAt;
        this.authorities = source.authorities;
        this.tokenType = tokenType == null ? AuthTokenType.USER : tokenType;
        this.actorUserId = actorUserId == null ? source.userId : actorUserId;
        this.demoSessionId = demoSessionId;
    }

    public LoginUser withTokenContext(AuthTokenType tokenType, Long actorUserId, String demoSessionId) {
        return new LoginUser(this, tokenType, actorUserId, demoSessionId);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return expiresAt == null || expiresAt.isAfter(LocalDateTime.now());
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return status == UserStatus.ACTIVE;
    }
}

