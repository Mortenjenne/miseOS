package app.security;

import app.config.ApplicationConfig;
import app.config.HibernateTestConfig;
import app.dtos.security.LoginRequestDTO;
import app.exceptions.AuthenticationException;
import app.persistence.daos.impl.UserDAO;
import app.persistence.entities.IEntity;
import app.services.ISecurityService;
import app.services.impl.SecurityService;
import app.testutils.TestAuthenticationUtil;
import app.testutils.TestCleanDB;
import app.testutils.TestPopulator;
import io.javalin.Javalin;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R2: no brute-force protection, login response times allow account enumeration, and weak passwords
 * are accepted (AF-09 and AF-10).
 * The tests describe the expected secure behaviour and fail as long as the finding exists.
 * The server is started for each test, so failed attempts in one test do not affect the next one.
 */
class BruteForceProtectionTest
{
    private static final int TEST_PORT = 7796;
    private static final int ATTEMPTS = 15;

    private EntityManagerFactory emf;
    private Javalin app;
    private Map<String, IEntity> seeded;

    @BeforeEach
    void setup()
    {
        emf = HibernateTestConfig.getEntityManagerFactory();
        TestCleanDB.truncateTables(emf);
        TestPopulator populator = new TestPopulator(emf);
        populator.populate();
        seeded = populator.getSeededData();

        app = ApplicationConfig.startServer(TEST_PORT, emf);
        RestAssured.baseURI = "http://localhost";
        RestAssured.port = TEST_PORT;
        RestAssured.basePath = "/api/v1";
    }

    @AfterEach
    void stopServer()
    {
        ApplicationConfig.stopServer(app);
    }

    @Test
    @DisplayName("R2: Repeated failed logins are limited with 429 (MISE-56)")
    void repeatedFailedLoginsAreLimited()
    {
        boolean limited = false;
        for (int i = 0; i < ATTEMPTS && !limited; i++)
        {
            limited = loginStatus("claire@pastry.com", "Wrong-password-" + i) == 429;
        }
        assertTrue(limited, "No 429 after " + ATTEMPTS + " failed logins in a row");
    }

    @Test
    @DisplayName("R2: Repeated failed password changes are limited with 429 (MISE-61)")
    void repeatedFailedPasswordChangesAreLimited()
    {
        String token = TestAuthenticationUtil.bearerToken("claire@pastry.com", "Hash2");
        long claireId = seeded.get("user_claire").getId();

        boolean limited = false;
        for (int i = 0; i < ATTEMPTS && !limited; i++)
        {
            limited = given()
                .header("Authorization", token)
                .contentType(ContentType.JSON)
                .body("{\"currentPassword\":\"Wrong-password-" + i + "\",\"newPassword\":\"soup ladle friday\"}")
                .when()
                .patch("/users/" + claireId + "/password")
                .statusCode() == 429;
        }
        assertTrue(limited, "No 429 after " + ATTEMPTS + " failed password changes in a row");
    }

    @Test
    @DisplayName("R2: The response time does not reveal whether an email exists (MISE-57)")
    void responseTimeDoesNotRevealKnownEmail()
    {
        // Measured on the service, so the limit on failed attempts does not affect the result
        ISecurityService service = new SecurityService(
            new UserDAO(emf), "test", "0123456789012345678901234567890123456789", 60_000);
        // Registered through the API, so the password is hashed with the same cost as in production
        given()
            .contentType(ContentType.JSON)
            .body(registerBody("Soup-Ladle-Friday-1"))
            .when()
            .post("/auth/register")
            .then()
            .statusCode(201);
        failedLoginNanos(service, "eve@test.dk");
        failedLoginNanos(service, "nobody@pastry.com");

        long[] known = new long[9];
        long[] unknown = new long[9];
        for (int i = 0; i < known.length; i++)
        {
            known[i] = failedLoginNanos(service, "eve@test.dk");
            unknown[i] = failedLoginNanos(service, "nobody@pastry.com");
        }
        Arrays.sort(known);
        Arrays.sort(unknown);
        double ratio = (double) known[4] / unknown[4];

        assertTrue(ratio > 0.5 && ratio < 2, "A known email takes %.1f times as long as an unknown one".formatted(ratio));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Password1", "Password123", "Password1234"})
    @DisplayName("R2: Short or common passwords are rejected at registration (MISE-60)")
    void weakPasswordIsRejected(String password)
    {
        given()
            .contentType(ContentType.JSON)
            .body(registerBody(password))
            .when()
            .post("/auth/register")
            .then()
            .statusCode(400);
    }

    @Test
    @DisplayName("R2: A long passphrase without uppercase letters and numbers is accepted (AF-10)")
    void passphraseIsAccepted()
    {
        given()
            .contentType(ContentType.JSON)
            .body(registerBody("soup ladle friday"))
            .when()
            .post("/auth/register")
            .then()
            .statusCode(201);
    }

    @Test
    @DisplayName("R2: One password tried on many accounts is limited, also with a fake X-Forwarded-For")
    void passwordSprayingIsLimited()
    {
        boolean limited = false;
        for (int i = 0; i < ATTEMPTS && !limited; i++)
        {
            limited = given()
                .header("X-Forwarded-For", "10.0.0." + i)
                .contentType(ContentType.JSON)
                .body(new LoginRequestDTO("user" + i + "@test.dk", "Wrong-password"))
                .when()
                .post("/auth/login")
                .statusCode() == 429;
        }
        assertTrue(limited, "No 429 after " + ATTEMPTS + " accounts from the same address");
    }

    @Test
    @DisplayName("R2: The answer says how long to wait")
    void limitedAnswerHasRetryAfter()
    {
        for (int i = 0; i < 5; i++)
        {
            loginStatus("claire@pastry.com", "Wrong-password-" + i);
        }

        given()
            .contentType(ContentType.JSON)
            .body(new LoginRequestDTO("claire@pastry.com", "Hash2"))
            .when()
            .post("/auth/login")
            .then()
            .statusCode(429)
            .header("Retry-After", Integer::parseInt, allOf(greaterThan(0), lessThanOrEqualTo(30)));
    }

    @Test
    @DisplayName("Control: Many correct logins from the same address are not limited")
    void correctLoginsAreNotLimited()
    {
        for (int i = 0; i < ATTEMPTS; i++)
        {
            Assertions.assertEquals(200, loginStatus("claire@pastry.com", "Hash2"));
        }
    }

    @Test
    @DisplayName("Control: A user who types the password wrong three times can still log in")
    void fewFailedLoginsDoNotBlockTheUser()
    {
        for (int i = 0; i < 3; i++)
        {
            loginStatus("claire@pastry.com", "Wrong-password-" + i);
        }
        Assertions.assertEquals(200, loginStatus("claire@pastry.com", "Hash2"));
    }

    private int loginStatus(String email, String password)
    {
        return given()
            .contentType(ContentType.JSON)
            .body(new LoginRequestDTO(email, password))
            .when()
            .post("/auth/login")
            .statusCode();
    }

    private long failedLoginNanos(ISecurityService service, String email)
    {
        long start = System.nanoTime();
        assertThrows(AuthenticationException.class, () -> service.login(new LoginRequestDTO(email, "Wrong-password")));
        return System.nanoTime() - start;
    }

    private String registerBody(String password)
    {
        return """
            {"firstName":"Eve","lastName":"Test","email":"eve@test.dk","password":"%s"}
            """.formatted(password);
    }
}
