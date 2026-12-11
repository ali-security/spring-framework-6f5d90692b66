/*
 * Copyright 2002-2018 the original author or authors.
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

package org.springframework.web.reactive.function.server;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * @author Arjen Poutsma
 */
public class PathResourceLookupFunctionTests {

	@Rule
	public final TemporaryFolder temporaryFolder = new TemporaryFolder();


	@Test
	public void normal() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction
				function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/response.txt"))
				.build();
		Mono<Resource> result = function.apply(request);

		File expected = new ClassPathResource("response.txt", getClass()).getFile();
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return expected.equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

	@Test
	public void subPath() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/child/response.txt"))
				.build();
		Mono<Resource> result = function.apply(request);
		String path = "org/springframework/web/reactive/function/server/child/response.txt";
		File expected = new ClassPathResource(path).getFile();
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return expected.equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

	@Test
	public void notFound() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/foo"))
				.build();
		Mono<Resource> result = function.apply(request);
		StepVerifier.create(result)
				.expectComplete()
				.verify();
	}

	@Test
	public void encodedPathTraversal() throws Exception {
		// Use a location that must never be consulted: i.e. we're only testing upfront validations...
		Resource location = mock(Resource.class);
		given(location.createRelative(any())).willThrow(new AssertionError("Resource should not be resolved"));

		// Singly encoded
		testEncodedPathTraversal(location, "/resources/%2E%2E/testsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%2E%2E%2Ftestsecret/secret.txt");

		// Doubly encoded
		testEncodedPathTraversal(location, "/resources/%252E%252E/testsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%252E%252E%252Ftestsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%252F%252F%252E%252E%252F%252F%252E%252E/testsecret/secret.txt");
	}

	@Test // CVE-2026-41843
	public void protectedDirectoriesAreCaseInsensitive() throws Exception {
		// Use a location that must never be consulted: i.e. we're only testing upfront validations...
		Resource location = mock(Resource.class);
		given(location.createRelative(any())).willThrow(new AssertionError("Resource should not be resolved"));

		testEncodedPathTraversal(location, "/resources/WEB-INF/web.xml");
		testEncodedPathTraversal(location, "/resources/web-inf/web.xml");
		testEncodedPathTraversal(location, "/resources/Web-Inf/web.xml");
		testEncodedPathTraversal(location, "/resources/META-INF/MANIFEST.MF");
		testEncodedPathTraversal(location, "/resources/meta-inf/manifest.mf");
		testEncodedPathTraversal(location, "/resources/Meta-Inf/MANIFEST.MF");
		testEncodedPathTraversal(location, "/resources/%77eb-inf/web.xml");
	}

	private void testEncodedPathTraversal(Resource location, String requestPath) throws Exception {
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("https://localhost" + requestPath))
				.build();

		StepVerifier.create(function.apply(request))
				.expectComplete()
				.verify();
	}

	@Test  // CVE-2024-38819
	public void fileSystemPathTraversal() throws Exception {
		Files.write(this.temporaryFolder.getRoot().toPath().resolve("secret.txt"),
				"secret".getBytes(StandardCharsets.UTF_8));
		Path locationFolder = this.temporaryFolder.newFolder("public").toPath();
		Files.write(locationFolder.resolve("response.txt"), "public".getBytes(StandardCharsets.UTF_8));

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**",
				new FileSystemResource(locationFolder.toString() + "/"));

		// A legitimate resource under the location is still served
		expectResource(function, "/resources/response.txt");

		// Encoded "//../": StringUtils#cleanPath cancels the ".." against the empty
		// path segment, while the file system does not, escaping the location
		expectEmpty(function, "/resources/%2F%2F..%2Fsecret.txt");
		expectEmpty(function, "/resources/%2F%2F%2E%2E%2Fsecret.txt");
		expectEmpty(function, "/resources/%252F%252F%252E%252E%252Fsecret.txt");

		// Encoded and doubly encoded "../"
		expectEmpty(function, "/resources/%2E%2E%2Fsecret.txt");
		expectEmpty(function, "/resources/%252E%252E%252Fsecret.txt");

		// Doubly encoded "../" against a URL location, which decodes once more on access
		PathResourceLookupFunction urlFunction = new PathResourceLookupFunction("/resources/**",
				new UrlResource(locationFolder.toUri()));
		expectResource(urlFunction, "/resources/response.txt");
		expectEmpty(urlFunction, "/resources/%252E%252E%252Fsecret.txt");
		expectEmpty(urlFunction, "/resources/%252E%252E/secret.txt");
	}

	@Test  // CVE-2024-38819
	public void symbolicLinkPathTraversal() throws Exception {
		File root = this.temporaryFolder.getRoot();
		Files.write(root.toPath().resolve("secret.txt"), "secret".getBytes(StandardCharsets.UTF_8));
		Path target = this.temporaryFolder.newFolder("target").toPath();
		Files.write(target.resolve("linked.txt"), "linked".getBytes(StandardCharsets.UTF_8));
		Path locationFolder = this.temporaryFolder.newFolder("public").toPath();
		try {
			Files.createSymbolicLink(locationFolder.resolve("link"), target);
		}
		catch (IOException | UnsupportedOperationException ex) {
			Assume.assumeNoException("Symbolic links not supported", ex);
		}

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**",
				new FileSystemResource(locationFolder.toString() + "/"));

		// The symbolic link is followed for legitimate requests
		expectResource(function, "/resources/link/linked.txt");

		// "link/.." is the location according to StringUtils#cleanPath, while the
		// file system resolves it against the target of the link, escaping the location
		expectEmpty(function, "/resources/link/%2e%2e/secret.txt");
		expectEmpty(function, "/resources/link/%2E%2E%2Fsecret.txt");
		expectEmpty(function, "/resources/link/../secret.txt");
		expectEmpty(function, "/resources/link/%252e%252e/secret.txt");
	}

	private void expectResource(PathResourceLookupFunction function, String requestPath) throws Exception {
		StepVerifier.create(function.apply(request(requestPath)))
				.expectNextCount(1)
				.expectComplete()
				.verify();
	}

	private void expectEmpty(PathResourceLookupFunction function, String requestPath) throws Exception {
		StepVerifier.create(function.apply(request(requestPath)))
				.expectComplete()
				.verify();
	}

	private MockServerRequest request(String requestPath) throws Exception {
		// Use the URI variant to keep the raw, encoded request path as-is
		return MockServerRequest.builder()
				.uri(new URI("http://localhost" + requestPath))
				.build();
	}

	@Test
	public void composeResourceLookupFunction() throws Exception {
		ClassPathResource defaultResource = new ClassPathResource("response.txt", getClass());

		Function<ServerRequest, Mono<Resource>> lookupFunction =
				new PathResourceLookupFunction("/resources/**",
						new ClassPathResource("org/springframework/web/reactive/function/server/"));

		Function<ServerRequest, Mono<Resource>> customLookupFunction =
				lookupFunction.andThen(resourceMono -> resourceMono
								.switchIfEmpty(Mono.just(defaultResource)));

		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/foo"))
				.build();

		Mono<Resource> result = customLookupFunction.apply(request);
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return defaultResource.getFile().equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

}
