package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.User;
import com.edumerge.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class UserService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserMapper userMapper, PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public User register(String username, String email, String password, String displayName) {
        User user = User.builder()
                .username(username)
                .email(email)
                .password(passwordEncoder.encode(password))
                .displayName(displayName)
                .status(1)
                .build();
        userMapper.insert(user);
        log.info("用户注册成功: id={}, username={}", user.getId(), username);
        return user;
    }

    @Transactional(readOnly = true)
    public User login(String username, String password) {

        // 先按用户名匹配，未命中再按邮箱匹配。
        // 刻意拆成两次单条件查询，而不是一条 username OR email：
        // username、email 各自都有 UNIQUE 约束，单条件查询天然只返回 0 或 1 行；
        // 而 OR 查询在「A 的用户名恰好等于 B 的邮箱」时会命中 2 行，
        // 使 selectOne 抛 TooManyResultsException，登录接口直接 500。
        User user = findByUsername(username);
        if (user == null) {
            user = getByEmail(username);//我真厉害哈哈哈哈哈白
        }
        if (user == null) {
            return null;
        }
        if (!passwordEncoder.matches(password, user.getPassword())) {
            return null;
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            return null;
        }
        return user;
    }

    @Transactional(readOnly = true)
    public User getById(Long id) {
        return userMapper.selectById(id);
    }

    @Transactional(readOnly = true)
    public boolean existsByUsername(String username) {
        return userMapper.selectCount(
                new LambdaQueryWrapper<User>().eq(User::getUsername, username)) > 0;
    }

    @Transactional(readOnly = true)
    public boolean existsByEmail(String email) {
        return userMapper.selectCount(
                new LambdaQueryWrapper<User>().eq(User::getEmail, email)) > 0;
    }

    /**
     * 用户名是否已被占用。
     *
     * 除了存在同名用户，还覆盖「该值已被他人用作邮箱」的情况：登录同时接受用户名和邮箱，
     * 两个命名空间必须互斥，否则会出现同一字符串既能匹配到某人用户名、又能匹配到另一人邮箱，
     * 登录查询命中两行。
     */
    @Transactional(readOnly = true)
    public boolean isUsernameTaken(String username) {
        return existsByUsername(username) || existsByEmail(username);
    }

    /**
     * 邮箱是否已被占用。
     *
     * 除了存在同邮箱用户，还覆盖「该值已被他人用作用户名」的情况，理由同
     * {@link #isUsernameTaken(String)}。
     */
    @Transactional(readOnly = true)
    public boolean isEmailTaken(String email) {
        return existsByEmail(email) || existsByUsername(email);
    }

    @Transactional(readOnly = true)
    public User getByEmail(String email) {
        return userMapper.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getEmail, email));
    }

    /** 按用户名精确查询 — 单条件命中 username 的 UNIQUE 约束，最多返回一行 */
    private User findByUsername(String username) {
        return userMapper.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getUsername, username));
    }

    @Transactional
    public void updatePassword(Long userId, String rawPassword) {
        User user = new User();
        user.setId(userId);
        user.setPassword(passwordEncoder.encode(rawPassword));
        userMapper.updateById(user);
    }

    @Transactional
    public void updateById(User user) {
        userMapper.updateById(user);
    }
}
