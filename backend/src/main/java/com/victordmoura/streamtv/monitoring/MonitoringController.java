package com.victordmoura.streamtv.monitoring;

import java.net.InetAddress;
import java.net.UnknownHostException;

import com.victordmoura.streamtv.config.MonitoringProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/monitoring")
public class MonitoringController {

	private final StreamTelemetryService telemetryService;
	private final MonitoringProperties properties;

	public MonitoringController(StreamTelemetryService telemetryService, MonitoringProperties properties) {
		this.telemetryService = telemetryService;
		this.properties = properties;
	}

	@GetMapping("/dashboard")
	public DashboardSnapshot getDashboard(HttpServletRequest request) {
		if (properties.loopbackOnly() && !isLoopback(request.getRemoteAddr())) {
			throw new MonitoringAccessDeniedException(
					"Monitoring endpoint is restricted to localhost (loopback)"
			);
		}
		return telemetryService.snapshot();
	}

	private boolean isLoopback(String remoteAddr) {
		if (remoteAddr == null || remoteAddr.isBlank()) {
			return false;
		}
		try {
			return InetAddress.getByName(remoteAddr).isLoopbackAddress();
		}
		catch (UnknownHostException ex) {
			return false;
		}
	}
}
