package app.testutils;

import app.dtos.security.LoginRequestDTO;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.restassured.http.ContentType;

import java.util.Date;

import static io.restassured.RestAssured.given;

public class TestAuthenticationUtil
{
    private TestAuthenticationUtil() {}

    private static String login(String email, String password)
    {
        LoginRequestDTO loginRequestDTO = new LoginRequestDTO(
            email,
            password
        );

        return given()
            .contentType(ContentType.JSON)
            .body(loginRequestDTO)
            .when()
            .post("/auth/login")
            .then()
            .statusCode(200)
            .extract()
            .path("token");
    }

    public static String bearerToken(String email, String password)
    {
        return "Bearer " + login(email, password);
    }

    // Signed with the key the tests run with, so the token is only rejected because it has expired
    public static String expiredBearerToken()
    {
        try
        {
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("gordon@kitchen.com")
                .issuer(System.getenv("ISSUER"))
                .claim("userId", 1L)
                .claim("tokenVersion", 0)
                .expirationTime(new Date(System.currentTimeMillis() - 60_000))
                .build();

            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(System.getenv("SECRET_KEY")));
            return "Bearer " + jwt.serialize();
        }
        catch (JOSEException e)
        {
            throw new IllegalStateException("Could not create an expired token", e);
        }
    }
}
