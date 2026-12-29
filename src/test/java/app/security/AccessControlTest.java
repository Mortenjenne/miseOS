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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The route overview (R4), and controls that legitimate use still works.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccessControlTest
{
    private static final int TEST_PORT = 7792;
    private static EntityManagerFactory emf;
    private static Javalin app;

    private Map<String, IEntity> seeded;
    private String headChefToken;
    private String lineCookToken;
    private long claireId;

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
        lineCookToken = TestAuthenticationUtil.bearerToken("claire@pastry.com", "Hash2");
        claireId = seeded.get("user_claire").getId();
    }

    @AfterAll
    static void stopServer()
    {
        ApplicationConfig.stopServer(app);
    }

    private String registerBody(String firstName, String email)
    {
        return """
            {"firstName":"%s","lastName":"Test","email":"%s","password":"soup ladle friday"}
            """.formatted(firstName, email);
    }

    // ---------- R4: the route overview ----------

    @Test
    @DisplayName("R4: The route overview is not available without login")
    void routeOverviewRequiresLogin()
    {
        given()
            .when()
            .get("/routes")
            .then()
            .statusCode(anyOf(is(401), is(403), is(404)));
    }

    @Test
    @DisplayName("Control: Staff can still connect to the notifications, and a connection without a token is closed")
    void webSocketStillWorks() throws Exception
    {
        String token = headChefToken.substring("Bearer ".length());

        assertEquals("open", webSocketResult("?token=" + token));
        assertEquals("closed 1008", webSocketResult(""));
    }

    private String webSocketResult(String query) throws Exception
    {
        CompletableFuture<String> closed = new CompletableFuture<>();
        WebSocket socket = HttpClient.newHttpClient().newWebSocketBuilder()
            .buildAsync(URI.create("ws://localhost:" + TEST_PORT + "/api/v1/notifications" + query), new WebSocket.Listener()
            {
                @Override
                public CompletionStage<?> onClose(WebSocket ws, int code, String reason)
                {
                    closed.complete("closed " + code);
                    return null;
                }
            })
            .get(5, TimeUnit.SECONDS);

        String result = closed.completeOnTimeout("open", 1, TimeUnit.SECONDS).get();
        socket.abort();
        return result;
    }

    // ---------- Registration ----------

    @Test
    @DisplayName("Control (MISE-31): A role field at registration is rejected and creates no account")
    void registrationRejectsRoleField()
    {
        given()
            .contentType(ContentType.JSON)
            .body("{\"firstName\":\"Eve\",\"lastName\":\"Test\",\"email\":\"eve@test.dk\",\"password\":\"soup ladle friday\",\"userRole\":\"HEAD_CHEF\"}")
            .when()
            .post("/auth/register")
            .then()
            .statusCode(400);

        given()
            .contentType(ContentType.JSON)
            .body("{\"email\":\"eve@test.dk\",\"password\":\"soup ladle friday\"}")
            .when()
            .post("/auth/login")
            .then()
            .statusCode(401);
    }

    // ---------- Legitimate use: change of email ----------

    @Test
    @DisplayName("Control (MISE-30): A HEAD_CHEF can change another user's email (AF-03)")
    void headChefCanChangeOthersEmail()
    {
        given()
            .header("Authorization", headChefToken)
            .contentType(ContentType.JSON)
            .body("{\"email\":\"new-email@test.dk\"}")
            .when()
            .patch("/users/" + claireId + "/email")
            .then()
            .statusCode(200);
    }
}
