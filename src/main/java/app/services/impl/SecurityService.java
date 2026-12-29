package app.services.impl;

import app.dtos.security.LoginRequestDTO;
import app.dtos.security.LoginResponseDTO;
import app.dtos.security.AuthenticatedUser;
import app.exceptions.AuthenticationException;
import app.persistence.daos.interfaces.IUserDAO;
import app.persistence.entities.User;
import app.services.ISecurityService;
import app.utils.PasswordUtil;
import app.utils.ValidationUtil;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.ParseException;
import java.util.Date;

public class SecurityService implements ISecurityService
{
    private static final Logger logger = LoggerFactory.getLogger(SecurityService.class);
    private static final String UNKNOWN_USER_HASH = PasswordUtil.hashPassword("unknown user", PasswordUtil.BCRYPT_COST);
    private final IUserDAO userDAO;
    private final String issuer;
    private final String secretKey;
    private final long expirationMs;

    public SecurityService(IUserDAO userDAO, String issuer, String secretKey, long expirationMs)
    {
        this.userDAO = userDAO;
        this.issuer = issuer;
        this.secretKey = secretKey;
        this.expirationMs = expirationMs;
        validateSecurityConfig();
    }

    @Override
    public LoginResponseDTO login(LoginRequestDTO dto)
    {
        validateLoginRequest(dto);

        User user = userDAO.findByEmail(dto.email().trim().toLowerCase()).orElse(null);

        if (user == null)
        {
            // Takes the same time as for a known email, so the response time does not reveal which emails exist
            PasswordUtil.verifyPassword(dto.password(), UNKNOWN_USER_HASH);
            throw new AuthenticationException("Invalid email or password");
        }

        if (!user.verifyPassword(dto.password()))
        {
            logger.warn("Login failed — wrong password for: {}", dto.email());
            throw new AuthenticationException("Invalid email or password");
        }

        String token = createToken(user);
        return toLoginResponseDTO(token, user);
    }

    @Override
    public void logout(AuthenticatedUser authUser)
    {
        ValidationUtil.validateNotNull(authUser, "Authenticated User");

        User user = userDAO.getByID(authUser.userId());
        user.invalidateTokens();
        userDAO.update(user);
    }

    private String createToken(User user)
    {
        try
        {
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(user.getEmail())
                .issuer(issuer)
                .claim("userId", user.getId())
                .claim("tokenVersion", user.getTokenVersion())
                .expirationTime(new Date(System.currentTimeMillis() + expirationMs))
                .issueTime(new Date())
                .build();

            JWSObject jwsObject = new JWSObject(
                new JWSHeader(JWSAlgorithm.HS256),
                new Payload(claims.toJSONObject())
            );

            jwsObject.sign(new MACSigner(secretKey));
            return jwsObject.serialize();
        }
        catch (JOSEException e)
        {
            throw new AuthenticationException("Could not create token");
        }
    }

    @Override
    public AuthenticatedUser verifyAndExtract(String token)
    {
        try
        {
            SignedJWT jwt = SignedJWT.parse(token);

            if (!jwt.verify(new MACVerifier(secretKey)))
                throw new AuthenticationException("Token signature invalid");

            JWTClaimsSet claims = getJwtClaimsSet(jwt);

            Long userId = claims.getLongClaim("userId");
            Integer tokenVersion = claims.getIntegerClaim("tokenVersion");

            if (userId == null || userId <= 0 || tokenVersion == null)
            {
                logger.warn("Token claims invalid — possible tampering");
                throw new AuthenticationException("Token claims invalid");
            }

            User user = findTokenOwner(userId);

            if (user.getTokenVersion() != tokenVersion)
                throw new AuthenticationException("Token is no longer valid");

            // The role comes from the database, so a role change takes effect immediately
            return new AuthenticatedUser(user.getId(), user.getEmail(), user.getUserRole());
        }
        catch (AuthenticationException e)
        {
            throw e;
        }
        catch (ParseException | JOSEException e)
        {
            throw new AuthenticationException("Token could not be verified");
        }
    }

    private User findTokenOwner(Long userId)
    {
        try
        {
            return userDAO.getByID(userId);
        }
        catch (EntityNotFoundException e)
        {
            throw new AuthenticationException("Token is no longer valid");
        }
    }

    private JWTClaimsSet getJwtClaimsSet(SignedJWT jwt) throws ParseException
    {
        JWTClaimsSet claims = jwt.getJWTClaimsSet();

        Date now = new Date();

        if (claims.getExpirationTime() == null || claims.getExpirationTime().before(now))
        {
            throw new AuthenticationException("Token has expired");
        }

        if (claims.getNotBeforeTime() != null && now.before(claims.getNotBeforeTime()))
        {
            throw new AuthenticationException("Token not active yet");
        }

        if (!issuer.equals(claims.getIssuer()))
        {
            throw new AuthenticationException("Token issuer invalid");
        }
        return claims;
    }

    private void validateLoginRequest(LoginRequestDTO dto)
    {
        ValidationUtil.validateNotNull(dto, "Login request");
        ValidationUtil.validateNotBlank(dto.email(), "Email");
        ValidationUtil.validateNotBlank(dto.password(), "Password");
    }

    private LoginResponseDTO toLoginResponseDTO(String token, User user)
    {
        return new LoginResponseDTO(
            token,
            user.getEmail(),
            user.getUserRole().name());
    }

    private void validateSecurityConfig()
    {
        if (issuer == null || issuer.isBlank())
        {
            throw new IllegalStateException("JWT issuer must be configured");
        }

        if (secretKey == null || secretKey.isBlank())
        {
            throw new IllegalStateException("JWT secret key must be configured");
        }

        if (secretKey.getBytes().length < 32)
        {
            throw new IllegalStateException("JWT secret key too short. Use at least 32 bytes");
        }

        if (expirationMs <= 0)
        {
            throw new IllegalStateException("JWT expiration must be > 0");
        }
    }
}
