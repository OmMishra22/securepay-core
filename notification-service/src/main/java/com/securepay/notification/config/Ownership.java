package com.securepay.notification.config;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Customer data isolation: a customer may only act on the profile id carried in their own token (claim "cid").
 * Used from @PreAuthorize as {@code @ownership.owns(authentication, #id)}.
 */
@Component("ownership")
public class Ownership {

    public boolean owns(Authentication authentication, Long resourceOwnerId) {
        if (resourceOwnerId == null || !(authentication instanceof JwtAuthenticationToken token)) {
            return false;
        }
        Object cid = token.getToken().getClaim("cid");
        if (cid instanceof Number n) {
            return n.longValue() == resourceOwnerId;
        }
        return cid != null && cid.toString().equals(String.valueOf(resourceOwnerId));
    }
}
