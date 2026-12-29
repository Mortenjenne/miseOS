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

import java.time.LocalDate;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;

/**
 * R3: a LINE_COOK can change their own station through PUT /users/{id}, although assigning
 * a station (PATCH /users/{id}/station/{stationId}) is only for the management (AF-24).
 * The tests describe the expected secure behaviour and fail as long as the finding exists.
 * The control tests show that legitimate use still works.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StationSelfAssignmentTest
{
    private static final int TEST_PORT = 7790;
    private static EntityManagerFactory emf;
    private static Javalin app;

    private Map<String, IEntity> seeded;
    private String headChefToken;
    private String lineCookToken;
    private long claireId;
    private long hotStationId;
    private long coldStationId;
    private long salmonDishId;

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

        claireId = seeded.get("user_claire").getId();          // LINE_COOK in Hot Kitchen
        hotStationId = seeded.get("station_hot").getId();
        coldStationId = seeded.get("station_cold").getId();
        salmonDishId = seeded.get("dish_salmon").getId();      // dish in Cold Kitchen
    }

    @AfterAll
    static void stopServer()
    {
        ApplicationConfig.stopServer(app);
    }

    private String profileBody(long stationId)
    {
        return """
            {
                "firstName": "Claire",
                "lastName": "Smyth",
                "stationId": %d
            }
            """.formatted(stationId);
    }

    private String dishSpecificRequestBody(long dishId)
    {
        return """
            {
              "name": "Smør",
              "quantity": 3.0,
              "unit": "KG",
              "requestType": "DISH_SPECIFIC",
              "deliveryDate": "%s",
              "dishId": %d
            }
            """.formatted(LocalDate.now().plusDays(3), dishId);
    }

    @Test
    @DisplayName("R3: A LINE_COOK cannot change their own station through the profile")
    void lineCookCannotChangeOwnStation()
    {
        given()
            .header("Authorization", lineCookToken)
            .contentType(ContentType.JSON)
            .body(profileBody(coldStationId))
            .when()
            .put("/users/" + claireId)
            .then()
            .statusCode(400);

        given()
            .header("Authorization", lineCookToken)
            .when()
            .get("/users/me")
            .then()
            .statusCode(200)
            .body("station.id", is((int) hotStationId));
    }

    @Test
    @DisplayName("R3: Changing station through the profile does not give access to another station's dish")
    void stationChangeDoesNotBypassDishCheck()
    {
        given()
            .header("Authorization", lineCookToken)
            .contentType(ContentType.JSON)
            .body(profileBody(coldStationId))
            .when()
            .put("/users/" + claireId);

        given()
            .header("Authorization", lineCookToken)
            .contentType(ContentType.JSON)
            .body(dishSpecificRequestBody(salmonDishId))
            .when()
            .post("/ingredient-requests")
            .then()
            .statusCode(403);
    }

    @Test
    @DisplayName("Control: A LINE_COOK can still update their own name")
    void lineCookCanUpdateOwnName()
    {
        given()
            .header("Authorization", lineCookToken)
            .contentType(ContentType.JSON)
            .body("{\"firstName\":\"Claire-Updated\",\"lastName\":\"Smyth\"}")
            .when()
            .put("/users/" + claireId)
            .then()
            .statusCode(200)
            .body("firstName", is("Claire-Updated"))
            .body("station.id", is((int) hotStationId));
    }

    @Test
    @DisplayName("Control: A HEAD_CHEF can still assign a station")
    void headChefCanAssignStation()
    {
        given()
            .header("Authorization", headChefToken)
            .when()
            .patch("/users/" + claireId + "/station/" + coldStationId)
            .then()
            .statusCode(200);

        given()
            .header("Authorization", lineCookToken)
            .when()
            .get("/users/me")
            .then()
            .statusCode(200)
            .body("station.id", is((int) coldStationId));
    }

    @Test
    @DisplayName("R3: A customer cannot be assigned a station (MISE-112)")
    void customerCannotBeAssignedStation()
    {
        long customerId = seeded.get("user_customer").getId();

        given()
            .header("Authorization", headChefToken)
            .when()
            .patch("/users/" + customerId + "/station/" + coldStationId)
            .then()
            .statusCode(400);
    }
}
