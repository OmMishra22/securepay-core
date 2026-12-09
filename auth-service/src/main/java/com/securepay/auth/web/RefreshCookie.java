package com.securepay.auth.web;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The refresh token travels only in an HttpOnly, SameSite=Strict cookie, so page scripts (and therefore any injected
 * script) can never read it. It is a session cookie: the browser drops it when it closes; the server-side expiry and
 * single-use rotation still apply. The path is the public gateway path of the auth endpoints, so the browser sends it
 * to nothing else. Set {@code AUTH_COOKIE_SECURE=true} whenever the gateway is served over HTTPS.
 */
@Component
public class RefreshCookie {

    static final String NAME = "sp_refresh";
    static final String PATH = "/api/auth";
    /** Custom header a cross-site form or image request cannot send; checked in addition to SameSite=Strict. */
    static final String CSRF_HEADER = "X-Requested-With";
    static final String CSRF_VALUE = "securepay-web";

    private final boolean secure;

    public RefreshCookie(@Value("${auth.cookie.secure:false}") boolean secure) {
        this.secure = secure;
    }

    public void write(HttpServletResponse response, String token) {
        response.addHeader(HttpHeaders.SET_COOKIE, builder(token).build().toString());
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, builder("").maxAge(0).build().toString());
    }

    public String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie c : cookies) {
            if (NAME.equals(c.getName())) return c.getValue();
        }
        return null;
    }

    public boolean hasCsrfHeader(HttpServletRequest request) {
        return CSRF_VALUE.equals(request.getHeader(CSRF_HEADER));
    }

    private ResponseCookie.ResponseCookieBuilder builder(String token) {
        return ResponseCookie.from(NAME, token).httpOnly(true).secure(secure).sameSite("Strict").path(PATH);
    }
}
