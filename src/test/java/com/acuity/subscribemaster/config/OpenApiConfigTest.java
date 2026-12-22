package com.acuity.subscribemaster.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.acuity.subscribemaster.support.BrandingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.info.BuildProperties;

/**
 * Unit tests for {@link OpenApiConfig}'s shared {@code OpenAPI} bean (#195), for the fallbacks
 * {@code OpenApiGroupsIT} can't reach: a build without {@code build-info.properties}, and a
 * deployment with no support or license values set.
 */
class OpenApiConfigTest {

  @Test
  void nothingSet_versionUnknown_noContactNoLicense() {
    // Arrange -- only the required product name, and no BuildProperties bean
    var branding = new BrandingProperties("Subscribe Master", null, null, null, null);
    var noBuildInfo = new DefaultListableBeanFactory().getBeanProvider(BuildProperties.class);

    // Act
    var info = new OpenApiConfig().subscribeMasterOpenApi(branding, noBuildInfo).getInfo();

    // Assert
    assertThat(info.getVersion()).isEqualTo("unknown");
    assertThat(info.getContact()).isNull();
    assertThat(info.getLicense()).isNull();
  }
}
