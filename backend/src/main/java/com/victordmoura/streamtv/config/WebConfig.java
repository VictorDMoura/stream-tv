package com.victordmoura.streamtv.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

@Configuration
public class WebConfig implements WebMvcConfigurer {

	private final CorsProperties corsProperties;
	private final WebProperties webProperties;

	public WebConfig(CorsProperties corsProperties, WebProperties webProperties) {
		this.corsProperties = corsProperties;
		this.webProperties = webProperties;
	}

	@Override
	public void addCorsMappings(CorsRegistry registry) {
		registry.addMapping("/api/**")
				.allowedOriginPatterns(corsProperties.allowedOriginPatterns().toArray(String[]::new))
				.allowedMethods("GET", "PUT", "DELETE", "HEAD", "OPTIONS")
				.allowedHeaders("Range", "Origin", "Accept", "Content-Type")
				.exposedHeaders("Accept-Ranges", "Content-Range", "Content-Length", "Content-Type")
				.maxAge(3600);
	}

	@Override
	public void addViewControllers(ViewControllerRegistry registry) {
		if (hasStaticWebDir()) {
			registry.addViewController("/").setViewName("forward:/index.html");
		}
	}

	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		webProperties.staticDirPath()
				.filter(Files::isDirectory)
				.ifPresent(dir -> registerStaticWebHandler(registry, dir));
	}

	private boolean hasStaticWebDir() {
		return webProperties.staticDirPath()
				.filter(Files::isDirectory)
				.map(dir -> dir.resolve("index.html"))
				.filter(Files::isRegularFile)
				.isPresent();
	}

	private void registerStaticWebHandler(ResourceHandlerRegistry registry, Path dir) {
		String locationUri = dir.toUri().toString();
		if (!locationUri.endsWith("/")) {
			locationUri += "/";
		}

		registry.addResourceHandler("/*.js", "/*.css", "/*.woff2", "/*.png", "/*.svg", "/*.ico")
				.addResourceLocations(locationUri)
				.setCacheControl(CacheControl.maxAge(365, TimeUnit.DAYS).cachePublic().immutable())
				.resourceChain(true);

		registry.addResourceHandler("/**")
				.addResourceLocations(locationUri)
				.setCacheControl(CacheControl.noCache())
				.resourceChain(true)
				.addResolver(new SpaFallbackResourceResolver());
	}

	private static final class SpaFallbackResourceResolver extends PathResourceResolver {

		@Override
		protected Resource getResource(String resourcePath, Resource location) throws IOException {
			if (isReservedBackendPath(resourcePath)) {
				return null;
			}
			Resource requested = super.getResource(resourcePath, location);
			if (requested != null) {
				return requested;
			}
			if (resourcePath.contains(".")) {
				return null;
			}
			return super.getResource("index.html", location);
		}

		private boolean isReservedBackendPath(String resourcePath) {
			String normalized = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
			return normalized.equals("api")
					|| normalized.startsWith("api/")
					|| normalized.equals("actuator")
					|| normalized.startsWith("actuator/");
		}
	}
}
