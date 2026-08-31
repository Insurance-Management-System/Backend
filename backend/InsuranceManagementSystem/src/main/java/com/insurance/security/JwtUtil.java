package com.insurance.security;

import java.util.List;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

@Component
public class JwtUtil {
	@Value("${jwt.secret}")
	private String jwtSecret;

	public Claims parseClaims(String token) {
		return Jwts.parser()
				.verifyWith(getSigningKey())
				.build()
				.parseSignedClaims(token)
				.getPayload();
	}

	public Long userId(Claims claims) {
		Object raw = claims.get("userId");
		return raw == null ? null : Long.valueOf(raw.toString());
	}

	public String email(Claims claims) {
		return claims.getSubject();
	}

	public String role(Claims claims) {
		Object raw = claims.get("role");
		return raw == null ? "CUSTOMER" : raw.toString();
	}

	public List<String> authorities(Claims claims) {
		return List.of("ROLE_" + role(claims));
	}

	private SecretKey getSigningKey() {
		return Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret));
	}
}
