package org.parasol.ui;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Map;

import io.quarkus.test.common.DevServicesContext;
import io.quarkus.test.common.QuarkusTestResourceConfigurableLifecycleManager;
import io.quarkus.test.common.TestResourceScope;
import io.quarkus.test.common.WithTestResource;

import io.quarkiverse.playwright.QuarkusPlaywrightManager;
import io.quarkiverse.playwright.WithPlaywright;

// Playwright 4.0.1 restricts its resource to each class. Share it only among tests with these settings (#326).
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@WithPlaywright(recordVideoDir = "target/playwright", slowMo = 500)
@WithTestResource(value = UiPlaywright.Resource.class, scope = TestResourceScope.MATCHING_RESOURCES)
@interface UiPlaywright {
	final class Resource implements QuarkusTestResourceConfigurableLifecycleManager<UiPlaywright>, DevServicesContext.ContextAware {
		private final QuarkusPlaywrightManager manager = new QuarkusPlaywrightManager();

		@Override
		public void init(UiPlaywright settings) {
			var options = settings.annotationType()
				.getAnnotation(WithPlaywright.class);
			this.manager.init(options);
		}

		@Override
		public void setIntegrationTestContext(DevServicesContext context) {
			this.manager.setIntegrationTestContext(context);
		}

		@Override
		public Map<String, String> start() {
			return this.manager.start();
		}

		@Override
		public void inject(TestInjector injector) {
			this.manager.inject(injector);
		}

		@Override
		public void stop() {
			this.manager.stop();
		}
	}
}