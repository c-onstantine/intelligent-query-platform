package com.iqp.security.support;

public class CurrentUser {

    private static final ThreadLocal<Long> USER_ID = new ThreadLocal<>();

    public static void set(Long userId) {
        USER_ID.set(userId);
    }

    public static Long get() {
        return USER_ID.get();
    }

    public static Long require() {
        Long id = USER_ID.get();
        if (id == null) {
            throw new IllegalStateException("未认证用户");
        }
        return id;
    }

    public static void clear() {
        USER_ID.remove();
    }
}
