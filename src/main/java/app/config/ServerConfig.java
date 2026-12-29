package app.config;

import app.controllers.IExceptionController;
import app.controllers.ISecurityController;
import app.enums.Role;
import app.exceptions.*;
import app.routes.ApiRoutes;
import app.utils.RequestUtil;
import io.javalin.Javalin;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.UUID;

public class ServerConfig
{
    private static final Logger logger = LoggerFactory.getLogger(ServerConfig.class);
    private static final String START_TIME = "start-time";
    private static final String REQ_ID = "request-id";

    private final ApiRoutes apiRoutes;
    private final IExceptionController exceptionController;
    private final ISecurityController securityController;

    public ServerConfig(ApiRoutes apiRoutes, IExceptionController exceptionController, ISecurityController securityController)
    {
        this.apiRoutes = apiRoutes;
        this.exceptionController = exceptionController;
        this.securityController = securityController;
    }

    public Javalin create()
    {
        return Javalin.create(config ->
        {
            config.startup.showJavalinBanner = false;
            config.router.contextPath = "/api/v1";
            config.contextResolver.ip = ctx -> RequestUtil.clientIp(
                ctx.req().getRemoteAddr(),
                ctx.header("X-Forwarded-For"),
                System.getenv("DEPLOYED") != null
            );
            if ("true".equals(System.getenv("ROUTE_OVERVIEW")))
            {
                // Lists all endpoints, so it is off unless it is turned on during development
                config.bundledPlugins.enableRouteOverview("/routes", Role.ANYONE);
            }
            config.bundledPlugins.enableCors(cors -> {
                cors.addRule(rule -> {
                    rule.allowHost(
                        "http://localhost:5173",
                        "https://miseos.corral.dk"
                    );

                    rule.allowCredentials = true;

                });
            });
            config.bundledPlugins.enableHttpAllowedMethodsOnRoutes();
            config.routes.apiBuilder(apiRoutes.getRoutes());
            configureMiddleWareLogging(config);
            configureMiddleWareSecurity(config);
            configureExceptions(config);
        });
    }

    private void configureMiddleWareSecurity(JavalinConfig config)
    {
        config.routes.beforeMatched(securityController::authenticate);
        config.routes.beforeMatched(securityController::authorize);
        config.routes.wsBefore("/notifications", ws -> ws.onConnect(securityController::authenticateWebSocket));
    }

    private void configureMiddleWareLogging(JavalinConfig config)
    {
        config.routes.before(this::logRequest);
        config.routes.after(this::logResponse);
    }

    private void configureExceptions(JavalinConfig config)
    {
        config.routes.exception(IllegalArgumentException.class, exceptionController::handleIllegalArgument);
        config.routes.exception(ValidationException.class, exceptionController::handleValidationException);
        config.routes.exception(EntityNotFoundException.class, exceptionController::handleEntityNotFound);
        config.routes.exception(IllegalStateException.class, exceptionController::handleIllegalState);
        config.routes.exception(ConflictException.class, exceptionController::handleConflict);
        config.routes.exception(UnauthorizedActionException.class, exceptionController::handleUnauthorized);
        config.routes.exception(AuthenticationException.class, exceptionController::handleAuthentication);
        config.routes.exception(TooManyAttemptsException.class, exceptionController::handleTooManyAttempts);
        config.routes.exception(AIIntegrationException.class, exceptionController::handleAIIntegration);
        config.routes.exception(WeatherIntegrationException.class, exceptionController::handleWeatherIntegration);
        config.routes.exception(TranslationException.class, exceptionController::handleTranslation);
        config.routes.exception(DatabaseException.class, exceptionController::handleDatabase);
        config.routes.exception(Exception.class, exceptionController::handleGenericException);
    }

    private void logRequest(Context ctx)
    {
        if (ctx.path().contains("/health")) {return;}

        String requestId = UUID.randomUUID().toString().substring(0, 8);
        ctx.attribute(REQ_ID, requestId);
        ctx.attribute(START_TIME, System.currentTimeMillis());

        String body = isSensitivePath(ctx.path()) ? "[CENSORED]" : ctx.body();

        if (!body.isBlank())
        {
            logger.info(
                "[{}] Incoming {} {} from {} | UA: {} | Payload: {}",
                requestId,
                ctx.method(),
                ctx.path(),
                ctx.ip(),
                ctx.userAgent(),
                body
            );
        }
        else
        {
            logger.info(
                "[{}] Incoming {} {} from {} | UA: {}",
                requestId,
                ctx.method(),
                ctx.path(),
                ctx.ip(),
                ctx.userAgent()
            );
        }
    }

    private void logResponse(Context ctx)
    {
        if (ctx.path().contains("/health")) {return;}

        Long start = ctx.attribute(START_TIME);
        String requestId = ctx.attribute(REQ_ID);

        if(start != null && requestId != null)
        {
            long duration = System.currentTimeMillis() - start;

            logger.info(
                "[{}] Response: {} {} -> {} ({} ms)",
                requestId,
                ctx.method(),
                ctx.path(),
                ctx.status(),
                duration
            );
        }
    }

    private boolean isSensitivePath(String path)
    {
        return path.contains("/login") || path.contains("/register") || path.contains("/password") || path.contains("/auth");
    }
}
