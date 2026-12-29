package app.security;

import app.config.DIContainer;
import app.config.HibernateTestConfig;
import app.config.ServerConfig;
import app.enums.Role;
import app.routes.ApiRoutes;
import app.testutils.TestAuthenticationUtil;
import app.testutils.TestCleanDB;
import app.testutils.TestPopulator;
import io.javalin.Javalin;
import io.javalin.apibuilder.EndpointGroup;
import io.restassured.RestAssured;
import org.junit.jupiter.api.*;

import static io.javalin.apibuilder.ApiBuilder.get;
import static io.javalin.apibuilder.ApiBuilder.post;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

/**
 * R4: a route without a role is treated as public (AF-19).
 * The tests describe the expected secure behaviour and fail as long as the finding exists.
 * The server uses the real ServerConfig and SecurityController, but only a few small test routes.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DenyByDefaultTest
{
    private static final int TEST_PORT = 7797;
    private static Javalin app;

    @BeforeAll
    static void startServer()
    {
        DIContainer di = DIContainer.getTestInstance(HibernateTestConfig.getEntityManagerFactory());
        app = new ServerConfig(testRoutes(di), di.getExceptionController(), di.getSecurityController()).create();
        app.start(TEST_PORT);
        RestAssured.baseURI = "http://localhost";
        RestAssured.port = TEST_PORT;
        RestAssured.basePath = "/api/v1";
    }

    @AfterAll
    static void stopServer()
    {
        app.stop();
    }

    private static ApiRoutes testRoutes(DIContainer di)
    {
        return new ApiRoutes(null, null, null, null, null, null, null, null, null, null, null, null)
        {
            @Override
            public EndpointGroup getRoutes()
            {
                return () ->
                {
                    get("forgotten-role", ctx -> ctx.result("secret"));
                    get("public", ctx -> ctx.result("open"), Role.ANYONE);
                    get("staff", ctx -> ctx.result("staff"), Role.KITCHEN_STAFF);
                    post("auth/login", di.getSecurityController()::login, Role.ANYONE);
                };
            }
        };
    }

    @Test
    @DisplayName("R4: A route where the role has been forgotten is closed")
    void routeWithoutRoleIsClosed()
    {
        given()
            .when()
            .get("/forgotten-role")
            .then()
            .statusCode(anyOf(is(401), is(403)))
            .body(not(containsString("secret")));
    }

    @Test
    @DisplayName("R4: A route where the role has been forgotten is also closed for a HEAD_CHEF")
    void routeWithoutRoleIsClosedForHeadChef()
    {
        TestCleanDB.truncateTables(HibernateTestConfig.getEntityManagerFactory());
        new TestPopulator(HibernateTestConfig.getEntityManagerFactory()).populate();

        given()
            .header("Authorization", TestAuthenticationUtil.bearerToken("gordon@kitchen.com", "Hash1"))
            .when()
            .get("/forgotten-role")
            .then()
            .statusCode(403)
            .body(not(containsString("secret")));
    }

    @Test
    @DisplayName("R4: HEAD follows the same role requirement as GET (MISE-119)")
    void headFollowsTheRoleOfGet()
    {
        given()
            .when()
            .head("/staff")
            .then()
            .statusCode(401);
    }

    @Test
    @DisplayName("Control: A public route can still be called without login")
    void publicRouteIsOpen()
    {
        given()
            .when()
            .get("/public")
            .then()
            .statusCode(200)
            .body(is("open"));
    }

    @Test
    @DisplayName("Control: The browser's preflight request still works for the frontend")
    void preflightStillWorks()
    {
        given()
            .header("Origin", "http://localhost:5173")
            .header("Access-Control-Request-Method", "GET")
            .header("Access-Control-Request-Headers", "authorization")
            .when()
            .options("/staff")
            .then()
            .statusCode(lessThan(300))
            .header("Access-Control-Allow-Origin", is("http://localhost:5173"));
    }
}
