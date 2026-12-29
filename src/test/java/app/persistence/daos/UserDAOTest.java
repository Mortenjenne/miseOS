package app.persistence.daos;

import app.config.HibernateTestConfig;
import app.enums.UserRole;
import app.persistence.daos.impl.UserDAO;
import app.persistence.daos.interfaces.IUserDAO;
import app.persistence.entities.IEntity;
import app.persistence.entities.Station;
import app.persistence.entities.User;
import app.testutils.TestCleanDB;
import app.testutils.TestPopulator;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.*;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UserDAOTest
{
    private final EntityManagerFactory emf = HibernateTestConfig.getEntityManagerFactory();
    private IUserDAO userDAO;
    private Map<String, IEntity> seeded;

    @BeforeEach
    void setUp()
    {
        TestCleanDB.truncateTables(emf);
        TestPopulator populator = new TestPopulator(emf);
        populator.populate();
        seeded = populator.getSeededData();
        userDAO = new UserDAO(emf);
    }

    @Test
    @DisplayName("Create - Should persist user")
    void create()
    {
        User newUser = new User("Jamie", "Oliver", "jamie@chef.com", "hash", UserRole.LINE_COOK);

        User result = userDAO.create(newUser);

        assertThat(result.getId(), notNullValue());
        assertThat(result.getUserRole(), is(UserRole.LINE_COOK));
        assertThat(result.getFirstName(), is("Jamie"));
        assertThat(result.getLastName(), is("Oliver"));
    }

    @Test
    @DisplayName("Create - should throw exception when user is null")
    void createNullUserThrowsException()
    {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> userDAO.create(null));

        assertTrue(exception.getMessage().contains("User cannot be null"));
    }

    @Test
    @DisplayName("Create - should throw exception when email is duplicate")
    void createDuplicateEmailThrowsException() {

        User gordon = (User) seeded.get("user_gordon");
        User duplicate = new User("Fake", "Gordon", gordon.getEmail(), "hash", UserRole.LINE_COOK);

        assertThrows(Exception.class, () -> userDAO.create(duplicate));
    }

    @Test
    @DisplayName("Test retrieving all users")
    void getAll()
    {
        Set<User> users = userDAO.getAll();

        assertThat(users, hasSize(5));
        assertThat(users, containsInAnyOrder(seeded.get("user_gordon"), seeded.get("user_claire"), seeded.get("user_marco"), seeded.get("user_rene"), seeded.get("user_customer")));
    }

    @Test
    @DisplayName("Get by id - Should retrieve user")
    void getByID()
    {
        User seed = (User) seeded.get("user_gordon");
        User fetched = userDAO.getByID(seed.getId());
        assertThat(fetched.getId(), is(seed.getId()));
        assertThat(fetched.getFirstName(), is(seed.getFirstName()));
        assertThat(fetched.getLastName(), is(seed.getLastName()));
        assertThat(fetched.getEmail(), is(seed.getEmail()));
        assertThat(fetched.getUserRole(), is(seed.getUserRole()));
    }

    @Test
    @DisplayName("Get by id - Should throw EntityNotFoundException when user doesn't exist")
    void getByIDNotFoundThrowsException() {

        EntityNotFoundException exception = assertThrows(EntityNotFoundException.class, () -> userDAO.getByID(999L));

        assertTrue(exception.getMessage().contains("999"));
        assertTrue(exception.getMessage().contains("not found"));
    }

    @Test
    @DisplayName("Update - Should update a user")
    void update()
    {
        User seed = (User) seeded.get("user_gordon");
        Station grill = (Station) seeded.get("station_grill");

        seed.update(
            "Dak",
            "Wichangoen"
        );
        seed.assignToStation(grill);

        User updated = userDAO.update(seed);

        assertThat(updated.getId(), is(seed.getId()));
        assertThat(updated.getFirstName(), is("Dak"));
        assertThat(updated.getStation(), is(grill));
        assertThat(updated.getStation().getStationName(),is(grill.getStationName()));

        User fetched = userDAO.getByID(seed.getId());
        assertThat(fetched.getLastName(), is("Wichangoen"));
    }

    @Test
    @DisplayName("Delete - Should delete a user")
    void delete()
    {
        User seed = (User) seeded.get("user_rene");
        Long id = seed.getId();

        boolean isDeleted = userDAO.delete(id);
        Set<User> users = userDAO.getAll();

        assertThat(isDeleted, is(true));
        assertThrows(EntityNotFoundException.class, () -> userDAO.getByID(id));
        assertThat(users, hasSize(4));
    }

    @Test
    @DisplayName("Find - Should find user by email")
    void findByEmail()
    {
        User seed = (User) seeded.get("user_claire");

        Optional<User> fetched = userDAO.findByEmail(seed.getEmail());

        assertTrue(fetched.isPresent());
        User user = fetched.get();
        assertThat(user.getEmail(), is(seed.getEmail()));
        assertThat(user.getId(), is(seed.getId()));
    }

    @Test
    @DisplayName("Find - Should not find user by email, when not present")
    void findByEmailNotPresent()
    {
        String email = "fake@email.dk";

        Optional<User> fetched = userDAO.findByEmail(email);

        assertTrue(fetched.isEmpty());
    }

    @Test
    @DisplayName("Find - Find users by role")
    void findByRole()
    {
        Set<User> cooks = userDAO.findByRole(UserRole.LINE_COOK);

        assertThat(cooks, hasSize(2));
        cooks.forEach(u -> assertThat(u.getUserRole(), is(UserRole.LINE_COOK)));
    }

    @Test
    @DisplayName("Find - Should find existing user with correct mail and not with incorrect")
    void existsByEmail()
    {
        User seed = (User) seeded.get("user_gordon");
        String nonExistingEmail = "fake@chef.com";

        assertThat(userDAO.existsByEmail(seed.getEmail()), is(true));
        assertThat(userDAO.existsByEmail(nonExistingEmail), is(false));
    }
}
