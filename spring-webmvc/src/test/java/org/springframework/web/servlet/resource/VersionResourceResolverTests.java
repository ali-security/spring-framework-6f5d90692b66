/*
 * Copyright 2002-2017 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.springframework.web.servlet.resource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hamcrest.Matcher;
import org.hamcrest.Matchers;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.test.MockHttpServletRequest;
import org.springframework.util.DigestUtils;

import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;
import static org.mockito.BDDMockito.*;

/**
 * Unit tests for {@link VersionResourceResolver}
 *
 * @author Brian Clozel
 * @author Sam Brannen
 */
public class VersionResourceResolverTests {

	@Rule
	public final TemporaryFolder temporaryFolder = new TemporaryFolder();

	private List<Resource> locations;

	private VersionResourceResolver resolver;

	private ResourceResolverChain chain;

	private VersionStrategy versionStrategy;


	@Before
	public void setup() {
		this.locations = new ArrayList<>();
		this.locations.add(new ClassPathResource("test/", getClass()));
		this.locations.add(new ClassPathResource("testalternatepath/", getClass()));

		this.resolver = new VersionResourceResolver();
		this.chain = mock(ResourceResolverChain.class);
		this.versionStrategy = mock(VersionStrategy.class);
	}

	@Test
	public void resolveResourceExisting() throws Exception {
		String file = "bar.css";
		Resource expected = new ClassPathResource("test/" + file, getClass());
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(expected);

		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, file, this.locations, this.chain);
		assertEquals(expected, actual);
		verify(this.chain, times(1)).resolveResource(null, file, this.locations);
		verify(this.versionStrategy, never()).extractVersion(file);
	}

	@Test
	public void resolveResourceNoVersionStrategy() throws Exception {
		String file = "missing.css";
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(null);

		this.resolver.setStrategyMap(Collections.emptyMap());
		Resource actual = this.resolver.resolveResourceInternal(null, file, this.locations, this.chain);
		assertNull(actual);
		verify(this.chain, times(1)).resolveResource(null, file, this.locations);
	}

	@Test
	public void resolveResourceNoVersionInPath() throws Exception {
		String file = "bar.css";
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(null);
		given(this.versionStrategy.extractVersion(file)).willReturn("");

		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, file, this.locations, this.chain);
		assertNull(actual);
		verify(this.chain, times(1)).resolveResource(null, file, this.locations);
		verify(this.versionStrategy, times(1)).extractVersion(file);
	}

	@Test
	public void resolveResourceNoResourceAfterVersionRemoved() throws Exception {
		String versionFile = "bar-version.css";
		String version = "version";
		String file = "bar.css";
		given(this.chain.resolveResource(null, versionFile, this.locations)).willReturn(null);
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(null);
		given(this.versionStrategy.extractVersion(versionFile)).willReturn(version);
		given(this.versionStrategy.removeVersion(versionFile, version)).willReturn(file);

		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, versionFile, this.locations, this.chain);
		assertNull(actual);
		verify(this.versionStrategy, times(1)).removeVersion(versionFile, version);
	}

	@Test
	public void resolveResourceVersionDoesNotMatch() throws Exception {
		String versionFile = "bar-version.css";
		String version = "version";
		String file = "bar.css";
		Resource expected = new ClassPathResource("test/" + file, getClass());
		given(this.chain.resolveResource(null, versionFile, this.locations)).willReturn(null);
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(expected);
		given(this.versionStrategy.extractVersion(versionFile)).willReturn(version);
		given(this.versionStrategy.removeVersion(versionFile, version)).willReturn(file);
		given(this.versionStrategy.getResourceVersion(expected)).willReturn("newer-version");

		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, versionFile, this.locations, this.chain);
		assertNull(actual);
		verify(this.versionStrategy, times(1)).getResourceVersion(expected);
	}

	@Test
	public void resolveResourceSuccess() throws Exception {
		String versionFile = "bar-version.css";
		String version = "version";
		String file = "bar.css";
		Resource expected = new ClassPathResource("test/" + file, getClass());
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/resources/bar-version.css");
		given(this.chain.resolveResource(request, versionFile, this.locations)).willReturn(null);
		given(this.chain.resolveResource(request, file, this.locations)).willReturn(expected);
		given(this.versionStrategy.extractVersion(versionFile)).willReturn(version);
		given(this.versionStrategy.removeVersion(versionFile, version)).willReturn(file);
		given(this.versionStrategy.getResourceVersion(expected)).willReturn(version);

		this.resolver
				.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(request, versionFile, this.locations, this.chain);
		assertEquals(expected.getFilename(), actual.getFilename());
		verify(this.versionStrategy, times(1)).getResourceVersion(expected);
		assertThat(actual, instanceOf(HttpResource.class));
		assertEquals("\"" + version + "\"", ((HttpResource)actual).getResponseHeaders().getETag());
	}

	@Test  // CVE-2026-41843
	public void resolveResourceIgnoresInvalidDeVersionedPath() throws Exception {
		String[] invalidPaths = {
				"../bar.css",
				"/../bar.css",
				"..\\bar.css",
				"..%2Fbar.css",
				"..%5Cbar.css",
				"%2E%2E/bar.css",
				"%252E%252E/bar.css",
				"/WEB-INF/web.xml",
				"/web-inf/web.xml",
				"/Web-Inf/web.xml",
				"/META-INF/MANIFEST.MF",
				"/meta-inf/manifest.mf",
				"/Meta-Inf/manifest.mf",
				"url:/foo.css",
				"file:/foo.css",
				""
		};
		for (String invalidPath : invalidPaths) {
			testResolveResourceIgnoresInvalidDeVersionedPath(invalidPath);
		}
	}

	private void testResolveResourceIgnoresInvalidDeVersionedPath(String invalidPath) {
		ResourceResolverChain chain = mock(ResourceResolverChain.class);
		VersionStrategy versionStrategy = mock(VersionStrategy.class);
		String versionFile = "bar-version.css";
		String version = "version";
		Resource expected = new ClassPathResource("test/bar.css", getClass());
		given(chain.resolveResource(null, versionFile, this.locations)).willReturn(null);
		given(chain.resolveResource(null, invalidPath, this.locations)).willReturn(expected);
		given(versionStrategy.extractVersion(versionFile)).willReturn(version);
		given(versionStrategy.removeVersion(versionFile, version)).willReturn(invalidPath);
		given(versionStrategy.getResourceVersion(expected)).willReturn(version);

		this.resolver.setStrategyMap(Collections.singletonMap("/**", versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, versionFile, this.locations, chain);

		assertNull("Resource resolved for de-versioned path [" + invalidPath + "]", actual);
		verify(chain, never()).resolveResource(null, invalidPath, this.locations);
	}

	@Test  // CVE-2026-41843
	public void resolveResourceWithFileSystemPathTraversal() throws Exception {
		byte[] secret = "secret".getBytes(StandardCharsets.UTF_8);
		Files.write(this.temporaryFolder.getRoot().toPath().resolve("secret"), secret);
		Files.write(this.temporaryFolder.getRoot().toPath().resolve("secret.txt"), secret);
		Path locationFolder = this.temporaryFolder.newFolder("public").toPath();
		byte[] content = "public".getBytes(StandardCharsets.UTF_8);
		Files.write(locationFolder.resolve("bar.css"), content);

		List<Resource> locations = Collections.singletonList(new FileSystemResource(locationFolder.toString() + "/"));
		this.resolver.addContentVersionStrategy("/**");
		ResourceResolverChain chain = new DefaultResourceResolverChain(
				Arrays.asList(this.resolver, new PathResourceResolver()));

		// A legitimate versioned resource under the location is still served
		String contentVersion = DigestUtils.md5DigestAsHex(content);
		Resource actual = chain.resolveResource(null, "bar-" + contentVersion + ".css", locations);
		assertNotNull(actual);
		assertEquals("bar.css", actual.getFilename());

		// Removing the version turns ".-{version}./" into "../", escaping the location
		String secretVersion = DigestUtils.md5DigestAsHex(secret);
		assertNull(chain.resolveResource(null, ".-" + secretVersion + "./secret", locations));

		// Removing every occurrence of the version (vs the last one only) escapes the location
		assertNull(chain.resolveResource(null, ".-" + secretVersion + "./secret-" + secretVersion + ".txt", locations));
	}

	@Test
	public void getStrategyForPath() throws Exception {
		Map<String, VersionStrategy> strategies = new HashMap<>();
		VersionStrategy jsStrategy = mock(VersionStrategy.class);
		VersionStrategy catchAllStrategy = mock(VersionStrategy.class);
		strategies.put("/**", catchAllStrategy);
		strategies.put("/**/*.js", jsStrategy);
		this.resolver.setStrategyMap(strategies);

		assertEquals(catchAllStrategy, this.resolver.getStrategyForPath("foo.css"));
		assertEquals(catchAllStrategy, this.resolver.getStrategyForPath("foo-js.css"));
		assertEquals(jsStrategy, this.resolver.getStrategyForPath("foo.js"));
		assertEquals(jsStrategy, this.resolver.getStrategyForPath("bar/foo.js"));
	}

	// SPR-13883
	@Test
	public void shouldConfigureFixedPrefixAutomatically() throws Exception {

		this.resolver.addFixedVersionStrategy("fixedversion", "/js/**", "/css/**", "/fixedversion/css/**");

		Matcher<VersionStrategy> matcher = Matchers.instanceOf(FixedVersionStrategy.class);
		assertThat(this.resolver.getStrategyMap().size(), is(4));
		assertThat(this.resolver.getStrategyForPath("js/something.js"), matcher);
		assertThat(this.resolver.getStrategyForPath("fixedversion/js/something.js"), matcher);
		assertThat(this.resolver.getStrategyForPath("css/something.css"), matcher);
		assertThat(this.resolver.getStrategyForPath("fixedversion/css/something.css"), matcher);
	}

	@Test // SPR-15372
	public void resolveUrlPathNoVersionStrategy() throws Exception {
		given(this.chain.resolveUrlPath("/foo.css", this.locations)).willReturn("/foo.css");
		String resolved = this.resolver.resolveUrlPathInternal("/foo.css", this.locations, this.chain);
		assertThat(resolved, is("/foo.css"));
	}


}
