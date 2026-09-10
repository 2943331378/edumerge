package com.edumerge.service;

import com.edumerge.entity.User;
import com.edumerge.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * UserService 单元测试
 *
 * 覆盖登录的「用户名或邮箱」匹配路径，以及注册前的占用检查。
 * 登录已改为两次单条件查询，理论上不可能再触发 selectOne 命中多行的异常。
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock private UserMapper userMapper;
    @Mock private PasswordEncoder passwordEncoder;

    @InjectMocks
    private UserService userService;

    private User activeUser() {
        return User.builder()
                .id(1L)
                .username("alice")
                .email("alice@example.com")
                .password("HASHED")
                .status(1)
                .build();
    }

    @Test
    void login_withUsername_matchesOnFirstQuery() {
        when(userMapper.selectOne(any())).thenReturn(activeUser());
        when(passwordEncoder.matches("raw", "HASHED")).thenReturn(true);

        User result = userService.login("alice", "raw");

        assertNotNull(result);
        assertEquals("alice", result.getUsername());
        // 用户名命中即返回，不再回退查邮箱
        verify(userMapper, times(1)).selectOne(any());
    }

    @Test
    void login_withEmail_fallsBackToSecondQuery() {
        // 第一次（按用户名）未命中，第二次（按邮箱）命中
        when(userMapper.selectOne(any())).thenReturn(null, activeUser());
        when(passwordEncoder.matches("raw", "HASHED")).thenReturn(true);

        User result = userService.login("alice@example.com", "raw");

        assertNotNull(result);
        assertEquals("alice@example.com", result.getEmail());
        verify(userMapper, times(2)).selectOne(any());
    }

    @Test
    void login_whenNeitherUsernameNorEmailMatches_returnsNull() {
        // mock 默认返回 null：两次查询都未命中
        assertNull(userService.login("nobody", "raw"));
        verify(userMapper, times(2)).selectOne(any());
    }

    @Test
    void login_withWrongPassword_returnsNull() {
        when(userMapper.selectOne(any())).thenReturn(activeUser());
        when(passwordEncoder.matches("wrong", "HASHED")).thenReturn(false);

        assertNull(userService.login("alice", "wrong"));
    }

    @Test
    void login_withDisabledUser_returnsNull() {
        User disabled = activeUser();
        disabled.setStatus(0);
        when(userMapper.selectOne(any())).thenReturn(disabled);
        when(passwordEncoder.matches("raw", "HASHED")).thenReturn(true);

        assertNull(userService.login("alice", "raw"));
    }

    @Test
    void isUsernameTaken_whenValueAlreadyUsedAsEmail_returnsTrue() {
        // existsByUsername → 0 条；existsByEmail → 1 条（该值已被他人当邮箱使用）
        when(userMapper.selectCount(any())).thenReturn(0L, 1L);

        assertTrue(userService.isUsernameTaken("alice@example.com"));
    }

    @Test
    void isEmailTaken_whenValueAlreadyUsedAsUsername_returnsTrue() {
        // existsByEmail → 0 条；existsByUsername → 1 条（该值已被他人当用户名使用）
        when(userMapper.selectCount(any())).thenReturn(0L, 1L);

        assertTrue(userService.isEmailTaken("bob"));
    }

    @Test
    void isUsernameTaken_whenFree_returnsFalse() {
        when(userMapper.selectCount(any())).thenReturn(0L);

        assertFalse(userService.isUsernameTaken("brandnew"));
    }
}
