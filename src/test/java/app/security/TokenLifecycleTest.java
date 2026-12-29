package app.security;

import app.config.ApplicationConfig;
import app.config.HibernateTestConfig;
import app.persistence.entities.IEntity;
import app.testutils.TestAuthenticationUtil;
import app.testutils.TestCleanDB;
import app.testutils.TestPopulator;
import io.javalin.Javalin;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.*;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * R1: tokens are not invalidated after demotion, deletion, password change or logout (AF-07).
 * The tests describe the expected secure behaviour and fail as long as the finding exists.
 * The control tests cover the part of the token validation that works, and legitimate use.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TokenLifecycleTest
{
    private static final int TEST_PORT = 7791;
    private static EntityManagerFactory emf;
    private static Javalin app;

    private Map<String, IEntity> seeded;
    private String headChefToken;

    @BeforeAll
    static void startServer()
    {
        emf = HibernateTestConfig.getEntityManagerFactory();
        app = ApplicationConfig.startServer(TEST_PORT, emf);
        RestAssured.baseURI = "http://localhost";
        RestAssured.port = TEST_PORT;
        RestAssured.basePath = "/api/v1";
    }

    @BeforeEach
    void setup()
    {
        TestCleanDB.truncateTables(emf);
        TestPopulator populator = new TestPopulator(emf);
        populator.populate();
        seeded = populator.getSeededData();
        headChefToken = TestAuthenticationUtil.bearerToken("gordon@kitchen.com", "Hash1");
    }

    @AfterAll
    static void stopServer()
    {
        ApplicationConfig.stopServer(app);
    }

    @Test
    @DisplayName("R1: A demoted SOUS_CHEF cannot use the old token for management functions")
    void oldTokenAfterDowngrade()
    {
        String marcoOldToken = TestAuthenticationUtil.bearerToken("marco@grill.com", "Hash3");
        long marcoId = seeded.get("user_marco").getId();

        given()
            .header("Authorization", marcoOldToken)
            .when()
            .get("/stations")
            .then()
            .statusCode(200);

        given()
            .header("Authorization", headChefToken)
            .contentType(ContentType.JSON)
            .body("{\"userRole\":\"LINE_COOK\"}")
            .when()
            .patch("/users/" + marcoId + "/role")
            .then()
            .statusCode(200);

        given()
            .header("Authorization", marcoOldToken)
            .when()
            .get("/stations")
            .then()
            .statusCode(403);
    }

    @Test
    @DisplayName("R1: The token of a deleted user no longer works")
    void oldTokenAfterDeletion()
    {
        String reneOldToken = TestAuthenticationUtil.bearerToken("rene@cold.com", "Hash4");
        long reneId = seeded.get("user_rene").getId();

        given()
            .header("Authorization", headChefToken)
            .when()
            .delete("/users/" + reneId)
            .then()
            .statusCode(org.hamcrest.Matchers.lessThan(300));

        given()
            .header("Authorization", reneOldToken)
            .when()
            .get("/dish-suggestions")
            .then()
            .statusCode(401);
    }

    @Test
    @DisplayName("R1: A token from before a password change no longer works")
    void oldTokenAfterPasswordChange()
    {
        String claireOldToken = TestAuthenticationUtil.bearerToken("claire@pastry.com", "Hash2");
        long claireId = seeded.get("user_claire").getId();

        given()
            .header("Authorization", claireOldToken)
            .contentType(ContentType.JSON)
            .body("{\"currentPassword\":\"Hash2\",\"newPassword\":\"new soup ladle friday\"}")
            .when()
            .patch("/users/" + claireId + "/password")
            .then()
            .statusCode(200);

        given()
            .header("Authorization", claireOldToken)
            .when()
            .get("/users/me")
            .then()
            .statusCode(401);
    }

    @Test
    @DisplayName("R1: A demoted HEAD_CHEF cannot use the old token to take the role back (MISE-63)")
    void demotedHeadChefCannotTakeRoleBack()
    {
        long marcoId = seeded.get("user_marco").getId();
        changeRole(marcoId, "HEAD_CHEF");
        String marcoOldToken = TestAuthenticationUtil.bearerToken("marco@grill.com", "Hash3");
        changeRole(marcoId, "LINE_COOK");

        given()
            .header("Authorization", marcoOldToken)
            .contentType(ContentType.JSON)
            .body("{\"userRole\":\"HEAD_CHEF\"}")
            .when()
            .patch("/users/" + marcoId + "/role")
            .then()
            .statusCode(anyOf(is(401), is(403)));

        given()
            .header("Authorization", headChefToken)
            .when()
            .get("/users/" + marcoId)
            .then()
            .statusCode(200)
            .body("userRole", is("LINE_COOK"));
    }

    @Test
    @DisplayName("R1: A token no longer works after logout, and the user can log in again (MISE-69)")
    void oldTokenAfterLogout()
    {
        String claireOldToken = TestAuthenticationUtil.bearerToken("claire@pastry.com", "Hash2");

        int logoutStatus = given()
            .header("Authorization", claireOldToken)
            .when()
            .post("/auth/logout")
            .statusCode();

        given()
            .header("Authorization", claireOldToken)
            .when()
            .get("/users/me")
            .then()
            .statusCode(401);

        assertEquals(204, logoutStatus);

        given()
            .header("Authorization", TestAuthenticationUtil.bearerToken("claire@pastry.com", "Hash2"))
            .when()
            .get("/users/me")
            .then()
            .statusCode(200);
    }

    @Test
    @DisplayName("Control: A new login works after a password change")
    void newLoginWorksAfterPasswordChange()
    {
        long claireId = seeded.get("user_claire").getId();

        given()
            .header("Authorization", TestAuthenticationUtil.bearerToken("claire@pastry.com", "Hash2"))
            .contentType(ContentType.JSON)
            .body("{\"currentPassword\":\"Hash2\",\"newPassword\":\"new soup ladle friday\"}")
            .when()
            .patch("/users/" + claireId + "/password")
            .then()
            .statusCode(200);

        given()
            .header("Authorization", TestAuthenticationUtil.bearerToken("claire@pastry.com", "new soup ladle friday"))
            .when()
            .get("/users/me")
            .then()
            .statusCode(200);
    }

    private void changeRole(long userId, String role)
    {
        given()
            .header("Authorization", headChefToken)
            .contentType(ContentType.JSON)
            .body("{\"userRole\":\"" + role + "\"}")
            .when()
            .patch("/users/" + userId + "/role")
            .then()
            .statusCode(200);
    }

    @Test
    @DisplayName("Control: A token with a changed signature is rejected")
    void tamperedSignatureIsRejected()
    {
        String token = TestAuthenticationUtil.bearerToken("claire@pastry.com", "Hash2");
        char last = token.charAt(token.length() - 1);
        String tampered = token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A');

        given()
            .header("Authorization", tampered)
            .when()
            .get("/users/me")
            .then()
            .statusCode(401);
    }

    @Test
    @DisplayName("Control: A token with alg:none is rejected")
    void algNoneIsRejected()
    {
        String token = TestAuthenticationUtil.bearerToken("claire@pastry.com", "Hash2").substring(7);
        String payload = token.split("\\.")[1];
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();

        for (String alg : new String[]{"none", "None", "nOnE"})
        {
            String header = enc.encodeToString(("{\"alg\":\"" + alg + "\"}").getBytes(StandardCharsets.UTF_8));
            given()
                .header("Authorization", "Bearer " + header + "." + payload + ".")
                .when()
                .get("/users/me")
                .then()
                .statusCode(401);
        }
    }
}
