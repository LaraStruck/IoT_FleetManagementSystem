package service;

import model.Communicator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;

/**
 * Service for handling simulated IoT device communication, registration, and updates.
 * Now using configurable environment variables for flexibility.
 *
 * @author Lara
 * @author Jasmin1707
 */
@Service
@Profile("simulated")
public class CommunicatorService implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger logger = LoggerFactory.getLogger(CommunicatorService.class);
    private final RestTemplate restTemplate;
    private final String deviceId = System.getenv("DEVICE_ID");
    private final String secretKey = System.getenv("SECRET_KEY");
    private final Communicator communicator = new Communicator(deviceId, secretKey);

    @Value("${communicator.backend.url}")
    private String backendUrl;

    @Value("${communicator.updater.url}")
     String updaterUrl;

    @Value("${communicator.led.url}")
    private String ledUrl;

    @Value("${communicator.heartbeat.interval:10000}")
    private long heartbeatInterval;

    @Value("${communicator.update.interval:20000}")
    private long updateCheckInterval;

    private boolean isRegistered = false;
    private String token = null;

    public CommunicatorService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
        logger.info("CommunicatorService initialized with Backend URL: {}", backendUrl);
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        logger.info("Application is ready, attempting to register device.");
        sendLedStatus("registration");
        registerDevice();
        sendHeartbeat();
    }

    private synchronized void registerDevice() {
        logger.debug("Preparing registration request for device: {}", communicator.getDeviceId());
        Map<String, Object> request = new HashMap<>();
        request.put("agentId", communicator.getDeviceId());
        request.put("secretKey", communicator.getSecretKey());

        int retryCount = 0;

        while (!isRegistered && retryCount < 2) {
            try {
                logger.info("Checking if device is already registered: {} (Attempt {})", communicator.getDeviceId(), retryCount + 1);
                ResponseEntity<Boolean> checkResponse = restTemplate.getForEntity(
                         backendUrl + "/" + communicator.getDeviceId() + "/exists", Boolean.class
                );
                logger.info("Lara" + checkResponse.toString());
                if (Boolean.TRUE.equals(checkResponse.getBody())) {
                    logger.info("Device already registered: {}", communicator.getDeviceId());
                    fetchAuthToken(request);
                    return;
                }

                logger.debug("Device not registered, sending registration request...");
                ResponseEntity<Map> response = restTemplate.postForEntity(backendUrl + "/register", request, Map.class);
                processRegistrationResponse(response);

            } catch (Exception e) {
                logger.error("Failed to register device. Retrying... ({})", ++retryCount, e);
                sendLedStatus("unsuccessful");
            }
        }

        if (!isRegistered) {
            logger.error("Device registration failed after multiple attempts.");
            sendLedStatus("unsuccessful");
        }
    }

    private void fetchAuthToken(Map<String, Object> request) {
        ResponseEntity<Map> response = restTemplate.postForEntity(backendUrl + "/getToken", request, Map.class);
        processRegistrationResponse(response);
    }

    private void processRegistrationResponse(ResponseEntity<Map> response) {
        Map responseBody = response.getBody();
        if (responseBody != null && responseBody.containsKey("token")) {
            String token = (String) responseBody.get("token");
            communicator.setJwtToken(token);
            this.token = token;
            isRegistered = true;
            sendLedStatus("successful");
            logger.info("Device successfully registered/reconnected.");
        } else {
            throw new RuntimeException("Registration response does not contain a valid token.");
        }
    }

    @Scheduled(fixedRateString = "${communicator.heartbeat.interval}")
    public void sendHeartbeat() {
        logger.info("Heartbeat triggered.");
        if (!isRegistered) {
            logger.warn("Device is not registered. Skipping heartbeat.");
            registerDevice();
            return;
        }

        Map<String, Object> request = Map.of("online", true);
        HttpHeaders headers = new HttpHeaders();
        headers.add("Authorization", "Bearer " + token);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(request, headers);

        try {
            restTemplate.put(backendUrl + "/status/" + communicator.getDeviceId(), entity);
            logger.info("Heartbeat sent for agent: {}", communicator.getDeviceId());
            sendLedStatus("online");
        } catch (Exception e) {
            logger.error("Failed to send heartbeat: {}", e.getMessage());
            sendLedStatus("offline");
        }
    }

    @Scheduled(fixedRateString = "${communicator.update.interval}")
    public void checkForUpdate() {
        if (!isRegistered) return;

        String url = backendUrl + "/" + communicator.getDeviceId() + "/update-check";
        try {
            ResponseEntity<Map> response = restTemplate.getForEntity(url, Map.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                Map<String, Object> responseBody = response.getBody();
                if (Boolean.TRUE.equals(responseBody.get("status"))) {
                    sendUpdateRequestToUpdater(
                            (String) responseBody.get("registry_url"),
                            (String) responseBody.get("image_name"),
                            (String) responseBody.get("tag")
                    );
                }
            }
        } catch (Exception e) {
            logger.error("Error checking for firmware update: {}", e.getMessage());
        }
    }

    public void sendUpdateRequestToUpdater(String registryUrl, String imageName, String tag) {
        Map<String, String> requestBody = Map.of(
                "registry_url", registryUrl,
                "image_name", imageName,
                "tag", tag
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, String>> requestEntity = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<String> response = restTemplate.exchange(updaterUrl, HttpMethod.PUT, requestEntity, String.class);
            boolean success = response.getStatusCode().is2xxSuccessful();
            sendLedStatus(success ? "updating" : "unsuccessful");
            sendUpdateStatus(success);
        } catch (Exception e) {
            logger.error("Error sending update request to updater: {}", e.getMessage());
            sendLedStatus("unsuccessful");
            sendUpdateStatus(false);
        }
    }

    public void sendUpdateStatus(boolean success) {
        String statusUrl = backendUrl + "/" + communicator.getDeviceId() + "/update-status";
        Map<String, Object> requestBody = Map.of(
                "status", success ? "success" : "failure",
                "deviceId", communicator.getDeviceId()
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> requestEntity = new HttpEntity<>(requestBody, headers);

        try {
            restTemplate.exchange(statusUrl, HttpMethod.PUT, requestEntity, String.class);
            logger.info("Update status sent to server: {}", success ? "success" : "failure");
        } catch (Exception e) {
            logger.error("Failed to send update status: {}", e.getMessage());
        }
    }

    private void sendLedStatus(String status) {
        Map<String, String> requestBody = Map.of("status", status);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, String>> requestEntity = new HttpEntity<>(requestBody, headers);

        try {
            restTemplate.postForEntity(ledUrl, requestEntity, String.class);
            logger.info("LED status updated: {}", status);
        } catch (Exception e) {
            logger.error("Failed to update LED status: {}", e.getMessage());
        }
    }
}
