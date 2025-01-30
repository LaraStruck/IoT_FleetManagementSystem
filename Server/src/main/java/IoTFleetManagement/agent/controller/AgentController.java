package IoTFleetManagement.agent.controller;

import IoTFleetManagement.agent.dto.AgentRegistrationRequest;
import IoTFleetManagement.agent.model.Agent;
import IoTFleetManagement.agent.model.AgentCategory;
import IoTFleetManagement.agent.repository.AgentCategoryRepository;
import IoTFleetManagement.agent.service.AgentService;
import IoTFleetManagement.common.exceptions.AlreadyExistsException;
import IoTFleetManagement.firmware.model.FirmwareVersion;
import IoTFleetManagement.user.model.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.crossstore.ChangeSetPersister;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import javax.naming.AuthenticationException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Controller class for managing IoT Agents in the fleet management system.
 * <p>
 * This class provides REST API endpoints to manage IoT agents, including adding new agents,
 * retrieving their status, and updating their online status.
 *
 * @author Lara
 * @author Jasmin1707
 * @author Miriam
 */
@RestController
@RequestMapping("/agents")
public class AgentController {
    private static final Logger log = LoggerFactory.getLogger(AgentController.class);
    @Autowired
    private final AgentService agentService;

    @Autowired
    private final AgentCategoryRepository categoryRepository;


    /**
     * Constructor to initialize the AgentController with the provided services.
     *
     * @param agentService   the service used to manage agents
     */
    public AgentController(AgentService agentService,  AgentCategoryRepository agentCategoryRepository) {
        this.agentService = agentService;
        this.categoryRepository = agentCategoryRepository;
    }

    /**
     * Retrieves a list of all agents in the system.
     *
     * @return a list of all agents
     */
    @GetMapping
    public List<Agent> getAllAgents() {
        return agentService.getAllAgents();
    }

    /**
     * Registers a new agent in the system and generates a JWT token for the agent.
     *
     * @param request the registration request containing `agentId` and `secretKey`
     * @return a ResponseEntity containing the agent ID and generated JWT token, or an error message if the registration fails
     */
    @PostMapping("/register")
    public ResponseEntity<?> registerAgent(@RequestBody AgentRegistrationRequest request) {
        try {
            // Create an Agent object from the registration request
            Agent agent = new Agent();
            agent.setAgentId(request.getAgentId());
            agent.setSecretKey(request.getSecretKey());

            // Use the addAgent method to register the agent
            Agent registeredAgent = agentService.addAgent(agent);
            // Return the agent ID and token in the response
            return ResponseEntity.ok(Map.of(
                    "agentId", registeredAgent.getAgentId(),
                    "token", registeredAgent.getToken()
            ));
        } catch (AlreadyExistsException ex) {
            log.warn("Agent already exists: {}", request.getAgentId());
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Agent with ID " + request.getAgentId() + " already exists."));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", ex.getMessage()));
        }
    }

    /**
     * Checks if an agent with the specified ID exists in the system.
     *
     * @param agentId the unique identifier of the agent
     * @return a ResponseEntity containing {@code true} if the agent exists, or {@code false} otherwise
     */
    @GetMapping("/{agentId}/exists")
    public ResponseEntity<Boolean> checkAgentExists(@PathVariable("agentId") String agentId) {
        boolean exists = agentService.agentExists(agentId);
        return ResponseEntity.ok(exists);
    }

    /**
     * Retrieves the online status of a specific agent by its unique ID.
     *
     * @param agentId the unique identifier of the agent
     * @return {@code true} if the agent is online, {@code false} otherwise
     * @throws ChangeSetPersister.NotFoundException if the agent is not found
     */
    //endpoint to retrieve the agent status
    @GetMapping("/{agentId}/status")
    public boolean getAgentStatus(@PathVariable("agentId") String agentId) throws ChangeSetPersister.NotFoundException {
        return agentService.getAgentStatus(agentId);

    }

    /**
     * Updates the online status of a specific agent.
     *
     * @param agentId           the unique identifier of the agent
     * @param statusUpdate      the status update request containing the new online status
     * @param authorizationHeader the authorization header containing the JWT token
     * @return a ResponseEntity containing a success message or an error message if the operation fails
     */
    //Endpoint to update the agent's status
    @PutMapping("/status/{agentId}")
    public ResponseEntity<String> updateAgentStatus(
            @PathVariable("agentId") String agentId,
            @RequestBody StatusUpdateRequest statusUpdate,
            @RequestHeader("Authorization") String authorizationHeader) {
        log.error("Update status for agent received: {}", agentId);
        try {
            // Extract the token from the Authorization header
            String token = authorizationHeader.replace("Bearer ", "");
            log.info("Token: {}", token);
            // Check if the agent exists in the database
            if (!agentService.agentExists(agentId)) {
                log.error("Agent not found: {}", agentId);
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Agent not found");
            }
            if(!agentService.validateToken(token, agentId)){
                log.error("Invalid token for agent: {}", token);
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid token" + token);
            }

            // Check if the request is valid (status update must not be null)
            if (statusUpdate == null) {
                log.warn("Invalid request body for agent: {}", agentId);
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid request body");
            }

            // Update the status in the database
            log.info("Updating status for agent: {}", agentId);
            agentService.updateAgentStatus(agentId, true);

            return ResponseEntity.ok("Status updated successfully.");
        } catch (Exception e) {
            log.error("Failed to update status: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to update status");
        }
    }


    /**
     * Handles exceptions when an agent is not found in the system.
     *
     * @param ignoredEx the exception that was thrown
     * @return a ResponseEntity containing an error message and the HTTPS status
     */
    @ExceptionHandler(ChangeSetPersister.NotFoundException.class)
    public ResponseEntity<String> handleNotFoundException(ChangeSetPersister.NotFoundException ignoredEx) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Resource not found");
    }

    /**
     * Handles the authentication of an agent and returns a token if the credentials are valid.
     *
     * @param request the request containing the agent ID and secret key for authentication.
     * @return a ResponseEntity containing a map with the agent ID and token if authentication is successful;
     *         returns an error response if the agent is not found or authentication fails.
     */
    @PostMapping("/getToken")
    public ResponseEntity<?> getTokenAgent(@RequestBody AgentRegistrationRequest request) {
        try {
            String agentId = request.getAgentId();
            String secretKey = request.getSecretKey();

            // Authenticate the agent
            Agent agent = agentService.authenticate(agentId, secretKey);
            // Check if the token is expired or null, generate a new one if necessary
            String token = agent.getToken();

            // Return the agent ID and token in the response
            return ResponseEntity.ok(Map.of(
                    "agentId", agent.getAgentId(),
                    "token", token
            ));
        } catch (ChangeSetPersister.NotFoundException ex) {
            log.warn("Agent not found: {}", request.getAgentId());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Agent not found."));
        } catch (AuthenticationException ex) {
            log.warn("Authentication failed for agent: {}", request.getAgentId());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Invalid credentials."));
        }
    }


    /**
     * Registers an agent for the authenticated user based on the provided secret key.
     *
     * @param secretKey the secret key of the agent to be registered
     * @return a ResponseEntity containing the registered Agent object
     * @throws RuntimeException if the user is not authenticated
     */
    @PostMapping("/registeragentforuser")
    public ResponseEntity<Agent> registerAgentForUser(@RequestParam String secretKey) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null || !authentication.isAuthenticated()) {
            log.warn("No authentication found or user not authenticated");
            throw new RuntimeException("User is not authenticated");
        }

        Object principal = authentication.getPrincipal();

        if (principal instanceof User) {
            User user = (User) principal;
            log.debug("Authenticated user: {}", user.getUsername());

            Agent agent = agentService.registerAgentToUser(secretKey, user);
            return ResponseEntity.ok(agent);
        } else {
            log.warn("Principal is not of type User. Actual type: {}", principal.getClass().getName());
            throw new RuntimeException("User is not authenticated");
        }
    }

    /**
     * Assigns an agent to a user based on their respective IDs.
     *
     * @param agentId the unique identifier of the agent
     * @param userId  the unique identifier of the user
     * @return a ResponseEntity containing the assigned Agent object
     */
    @PostMapping("/{agentId}/assign/{userId}")
    public ResponseEntity<Agent> assignAgentToUser(@PathVariable("agentId") Long agentId, @PathVariable("userId") Long userId) {
        Agent agent = agentService.assignAgentToUser(agentId, userId);
        return ResponseEntity.ok(agent);
    }

    /**
     * Retrieves the details of a specific agent by its unique ID.
     *
     * @param agentId the unique identifier of the agent
     * @return a ResponseEntity containing the agent details if found, or an error message if not found
     */
    @GetMapping("/{agentId}/details")
    public ResponseEntity<?> getAgentDetails(@PathVariable("agentId") String agentId) {
        Optional<Agent> agentOptional = agentService.getAgentByAgentId(agentId);

        if (agentOptional.isPresent()) {
            return ResponseEntity.ok(agentOptional.get());
        } else {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Agent not found");
        }
    }

    /**
     * Removes an agent from its assigned user by setting the user_id to NULL.
     *
     * @param agentId the unique identifier of the agent to be removed
     * @return a ResponseEntity indicating success or failure of the operation
     */
    @PostMapping("/{agentId}/remove")
    public ResponseEntity<String> removeAgentFromUser(@PathVariable("agentId") String agentId) {
        try {
            // Retrieve the agent by its agentId
            Optional<Agent> agentOptional = agentService.getAgentByAgentId(agentId);

            if (agentOptional.isEmpty()) {
                log.warn("Agent not found with ID: {}", agentId);
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Agent not found");
            }

            Agent agent = agentOptional.get();

            // Check if the agent is assigned to a user
            if (agent.getUser() == null) {
                log.info("Agent with ID: {} is already unassigned", agentId);
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Agent is already unassigned");
            }

            agent.setUser(null);
            agentService.saveAgent(agent);

            log.info("Agent with ID: {} successfully removed from user", agentId);
            return ResponseEntity.ok("Agent successfully removed from user");
        } catch (Exception e) {
            log.error("Error removing agent with ID: {}", agentId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to remove agent");
        }
    }

    /**
     * Assigns a firmware version to a specific agent.
     *
     * <p>This endpoint allows associating a firmware identified by its ID
     * with an agent identified by its ID. It updates the agent's record
     * to reflect the assigned firmware version.</p>
     *
     * <p><b>Endpoint:</b> {@code PUT /{agentId}/firmware/{firmwareId}}</p>
     *
     * @param agentId    the unique identifier of the agent to which the firmware will be assigned
     * @param firmwareId the unique identifier of the firmware to be assigned to the agent
     * @return the updated {@link Agent} object reflecting the assigned firmware
     */
    @PutMapping("/{agentId}/firmware/{firmwareId}")
    public Agent assignFirmwareToAgent(@PathVariable("agentId") Long agentId, @PathVariable("firmwareId") Long firmwareId) {
        return agentService.assignFirmwareToAgent(agentId, firmwareId);
    }

    /**
     * Endpoint to check if a firmware update is required for a given agent.
     *
     * <p>This endpoint retrieves the latest firmware version from the system and compares it
     * with the firmware version currently associated with the specified agent. If the agent's
     * firmware version is either {@code null} or does not match the latest version, an update
     * is deemed required, and the response includes the URL for the latest firmware.
     *
     * @return a {@link ResponseEntity} containing a map with the following keys:
     * status: "updateRequired" if an update is needed, "noUpdate" otherwise.
     * url: the URL of the latest firmware if an update is required, or {@code null} otherwise.
     * In case of an error, the response includes an error message and an HTTP 500 status.
     * @throws RuntimeException if the agent with the given ID is not found.
     */

    @PostMapping("/apply-action")
    public ResponseEntity<String> applyActionToAgents(@RequestBody Map<String, Object> request) {
        try {
            // Get the action and the list of agentIds from the requeset
            String action = (String) request.get("action");
            List<String> agentIds = (List<String>) request.get("devices");

            // Validates the request
            if (action == null || agentIds == null || agentIds.isEmpty()) {
                return ResponseEntity.badRequest().body("Action or agent list is missing.");
            }

            // Iterates over the agentIds and performs the action
            for (String agentId : agentIds) {
                Optional<Agent> agentOptional = agentService.getAgentByAgentId(agentId);
                if (agentOptional.isPresent()) {
                    Agent agent = agentOptional.get();
                    applyActionToAgent(agent, action);
                } else {
                    log.warn("Agent with ID {} not found", agentId);
                }
            }

            return ResponseEntity.ok("Action applied successfully to the selected agents.");
        } catch (Exception e) {
            log.error("Error applying action to agents: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("An error occurred while applying the action.");
        }
    }

    /**
     * Applies a specified action to a given IoT agent.
     *
     * <p>This method processes the requested action for a specific agent.
     * Actions are identified by a string and must be supported by the system.
     * If the action is unsupported, an {@link IllegalArgumentException} is thrown.</p>
     *
     * @param agent the {@link Agent} object to which the action will be applied
     * @param action the action to perform on the agent (e.g., "update")
     * @throws IllegalArgumentException if the action is unknown or unsupported
     */
    private void applyActionToAgent(Agent agent, String action) {
        if (action.equalsIgnoreCase("update")) {
            log.info("Updating agent with ID: {}", agent.getAgentId());
            // Code for when updating the agent goes here
        } else {
            log.warn("Unknown action: {}", action);
            throw new IllegalArgumentException("Unknown action: " + action);
        }
    }

    /**
     * Endpoint to check if a firmware update is required for a given agent.
     *
     * <p>This endpoint retrieves the latest firmware version from the system and compares it
     * with the firmware version currently associated with the specified agent. If the agent's
     * firmware version is either {@code null} or does not match the latest version, an update
     * is deemed required, and the response includes the URL for the latest firmware.
     *
     * @param agentId the unique identifier of the agent whose firmware update status is to be checked
     * @return a {@link ResponseEntity} containing a map with the following keys:
     * status: "updateRequired" if an update is needed, "noUpdate" otherwise.
     * url: the URL of the latest firmware if an update is required, or {@code null} otherwise.
     * In case of an error, the response includes an error message and an HTTP 500 status.
     * @throws RuntimeException if the agent with the given ID is not found.
     */
    @GetMapping("/{agentId}/update-check")
    public ResponseEntity<?> checkForFirmwareUpdate(@PathVariable("agentId") String agentId) {
        log.error("Checking for firmware update for agent: {}", agentId);
        boolean updateRequired = false;
        try {
            Agent agent = agentService.getAgentByAgentId(agentId)
                    .orElseThrow(() -> new RuntimeException("Agent not found"));

            FirmwareVersion latestFirmware = agent.getNewFirmware();
            if (latestFirmware!=null) {

                if (agent.getFirmwareVersion() != null ) {
                    updateRequired = !agent.getFirmwareVersion().equals(latestFirmware) && agentService.isUpdateAgentUpdateNeeded(agentId);
                    log.error("update required: {}, {}", updateRequired, latestFirmware.getUrl());
                } else if(agentService.isUpdateAgentUpdateNeeded(agentId)) {
                    updateRequired = true;
                }

                log.error("update required.");
                return ResponseEntity.ok(Map.of(
                        "status", updateRequired,
                        "registry_url", latestFirmware.getUrl(),
                        "image_name", latestFirmware.getImageName(),
                        "tag", latestFirmware.getTag()


                ));
            }else {
                    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of(
                            "error", "Unprocessable Entity",
                            "message", "The process cannot be executed because 'newFirmware' is not set."
                    ));

            }
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of(
                    "error", "Internal Server Error",
                    "message", e.getMessage()
            ));
        }
    }
    /**
     * Assigns tags to an agent by associating it with specific categories.
     *
     * @param agentId     the unique identifier of the agent
     * @param categoryIds a list of category IDs to assign as tags to the agent
     * @return a {@link ResponseEntity} containing a success message, or an error message if the operation fails
     */
    @PostMapping("/{agentId}/tags")
    public ResponseEntity<String> assignTagsToAgent(
            @PathVariable("agentId") Long agentId,
            @RequestBody List<Long> categoryIds) {
        try {
            agentService.assignCategoriesToAgent(agentId, categoryIds);
            return ResponseEntity.ok("Tags assigned successfully to agent with ID: " + agentId);
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
        }
    }

    /**
     * Filters agents by a specified tag name.
     *
     * @param tagName the name of the tag used to filter agents
     * @return a {@link ResponseEntity} containing a list of agents associated with the specified tag,
     *         or an empty list with a 404 status if no agents are found
     */
    @GetMapping("/filter")
    public ResponseEntity<List<Agent>> filterAgentsByTag(@RequestParam String tagName) {
        List<Agent> agents = agentService.findAgentsByCategory(tagName);
        if (agents.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(agents);
        }
        return ResponseEntity.ok(agents);
    }

    /**
     * Sets the update request flag to true for a specified agent.
     *
     * @param agentId the unique identifier of the agent
     * @return a {@link ResponseEntity} with a success message, or an error message if the agent is not found
     */
    @PutMapping("/{agentId}/update-request")
    public ResponseEntity<String> setUpdateRequestFlag(@PathVariable("agentId") String agentId) {
        try {
            agentService.setUpdateRequested(agentId, true);
            return ResponseEntity.ok("Update request flag set to true for agent ID: " + agentId);
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
        }
    }

    /**
     * Updates the firmware status of an agent based on the provided status and device ID.
     *
     * @param agentId             the unique identifier of the agent
     * @param body                a {@link Map} containing the update status and device ID
     * @param authorizationHeader the authorization token (optional)
     * @return a {@link ResponseEntity} containing a success or failure message, or an error message if an exception occurs
     */
    @PutMapping("/{agentId}/update-status")
    public ResponseEntity<?> updateAgentFirmwareStatus(
            @PathVariable("agentId") String agentId,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorizationHeader
    ) {
        String status = (String) body.get("status");
        String deviceId = (String) body.get("deviceId");

        log.info("Received firmware update status for agent: {}, deviceId: {}", agentId, deviceId);
        log.info("Status: {}", status);

        try {
            Agent agent = agentService.getAgentByAgentId(agentId)
                    .orElseThrow(() -> new RuntimeException("Agent not found with ID: " + agentId));

            String agentDatabaseId = agent.getAgentId();

            if ("success".equalsIgnoreCase(status)) {
                agentService.setUpdateRequested(agentDatabaseId, false);
                agentService.setCurrentFirmwareAfterUpdate(agentDatabaseId);
                return ResponseEntity.ok("Firmware update success for agentId: " + agentId);
            } else if ("failure".equalsIgnoreCase(status)) {
                agentService.setUpdateRequested(agentDatabaseId, true);
                return ResponseEntity.ok("Firmware update failed for agentId: " + agentId);
            } else {
                return ResponseEntity.badRequest().body("Unknown status value: " + status);
            }
        } catch (Exception ex) {
            log.error("Error updating firmware status for agent {}: {}", agentId, ex.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Could not update firmware status");
        }
    }

    /**
     * Creates a new tag (category) in the system.
     *
     * @param tagRequest a {@link Map} containing the tag name
     * @return a {@link ResponseEntity} with a success message if the tag is created, or a bad request message if the tag name is invalid
     */
    @PostMapping("/tags")
    public ResponseEntity<String> createTag(@RequestBody Map<String, String> tagRequest) {
        String tagName = tagRequest.get("name");
        if (tagName == null || tagName.isBlank()) {
            return ResponseEntity.badRequest().body("Tag name cannot be empty.");
        }

        AgentCategory newCategory = new AgentCategory();
        newCategory.setName(tagName);

        categoryRepository.save(newCategory);
        return ResponseEntity.ok("Tag '" + tagName + "' created successfully.");
    }
}