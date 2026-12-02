package com.tomochi.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tomochi.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 서버 한 대가 여러 도메인을 받아도 OAuth 콜백은 대표 도메인 하나로 받아요.
 * GitHub OAuth 앱은 콜백 주소를 하나만 등록할 수 있어서, 요청 도메인을 따라가면 별칭 도메인의 로그인이 막혀요.
 */
@IntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "OAUTH_REDIRECT_BASE_URL=https://api.tomochi.dev")
class OAuthRedirectBaseUrlTest {

	private static final String CHALLENGE = "uVzdJH4DNvZMUVLwHRcytsh0mwMr9gBB_R7DxseoPrw";

	@Autowired MockMvc mockMvc;

	@Test
	void 별칭_도메인으로_시작해도_콜백은_대표_도메인이다() throws Exception {
		String location = mockMvc.perform(get("https://dev-api.tomochi.dev/api/v1/auth/oauth2/github")
						.param("challenge", CHALLENGE))
				.andExpect(status().isFound())
				.andReturn().getResponse().getRedirectedUrl();

		String redirectUri = UriComponentsBuilder.fromUriString(location).build()
				.getQueryParams().getFirst("redirect_uri");
		assertThat(redirectUri).isEqualTo("https://api.tomochi.dev/api/v1/auth/oauth2/callback/github");
	}
}
