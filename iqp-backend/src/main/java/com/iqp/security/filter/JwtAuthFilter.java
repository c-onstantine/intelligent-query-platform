package com.iqp.security.filter;

import com.iqp.user.entity.SysUser;
import com.iqp.user.mapper.SysUserMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

import com.iqp.security.support.CurrentUser;
import com.iqp.security.service.JwtService;
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final SysUserMapper userMapper;

    /**
     * SSE 异步分发时也要执行：OncePerRequestFilter 默认跳过 async dispatch，
     * 导致 SecurityContext 为空 → AuthorizationFilter 抛 AccessDeniedException。
     * 重新执行可恢复 SecurityContext，避免 SSE 完成后控制台报错。
     */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            try {
                Claims claims = jwtService.parse(header.substring(7));
                Long userId = Long.valueOf(claims.getSubject());
                SysUser user = userMapper.selectById(userId);
                if (user == null || user.getStatus() == null || user.getStatus() != 1) {
                    throw new IllegalArgumentException("账号不可用");
                }
                int tokenVersion = claims.get("ver", Integer.class) == null ? 0 : claims.get("ver", Integer.class);
                int currentVersion = user.getTokenVersion() == null ? 0 : user.getTokenVersion();
                if (tokenVersion != currentVersion) {
                    throw new IllegalArgumentException("凭证已失效，请重新登录");
                }
                boolean admin = userMapper.findRoleCodes(userId).stream()
                        .anyMatch("ADMIN"::equalsIgnoreCase);
                CurrentUser.set(userId);
                UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                        user.getUsername(), null,
                        List.of(new SimpleGrantedAuthority(admin ? "ROLE_ADMIN" : "ROLE_USER")));
                SecurityContextHolder.getContext().setAuthentication(auth);
            } catch (Exception ignored) {
                SecurityContextHolder.clearContext();
                CurrentUser.clear();
            }
        }
        try {
            chain.doFilter(request, response);
        } finally {
            CurrentUser.clear();
        }
    }
}
