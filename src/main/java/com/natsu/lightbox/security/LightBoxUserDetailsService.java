package com.natsu.lightbox.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.UserMapper;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class LightBoxUserDetailsService implements UserDetailsService {

    private final UserMapper userMapper;

    public LightBoxUserDetailsService(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        UserEntity userEntity =
                userMapper.selectOne(new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, username));
        if (userEntity == null) {
            throw new UsernameNotFoundException("User not found");
        }
        return new LoginUser(userEntity);
    }
}
