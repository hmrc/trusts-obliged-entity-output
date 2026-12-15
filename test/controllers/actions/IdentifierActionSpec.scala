/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package controllers.actions

import com.github.tomakehurst.wiremock.client.WireMock.{status as _, *}
import helpers.ConnectorSpecHelper
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.libs.json.{JsValue, Json}
import play.api.mvc.{Action, BodyParsers, Results}
import play.api.test.FakeRequest
import play.api.test.Helpers.*
import services.AuthenticationService
import uk.gov.hmrc.auth.core.*

import scala.concurrent.ExecutionContext

class AuthActionSpec extends ConnectorSpecHelper {

  private val cc = stubControllerComponents()

  private val authorisePath = "/auth/authorise"

  private val fakeRequest = FakeRequest("POST", "")
    .withHeaders(CONTENT_TYPE -> "application/json", AUTHORIZATION -> "Bearer token")
    .withBody(Json.parse("{}"))

  override def applicationBuilder(): GuiceApplicationBuilder =
    super
      .applicationBuilder()
      .configure(
        "microservice.services.auth.port"        -> server.port(),
        "microservice.services.trusts-auth.port" -> server.port()
      )

  class Harness(authAction: IdentifierAction) {
    def onPageLoad(): Action[JsValue] = authAction.apply(cc.parsers.json)(_ => Results.Ok)
  }

  private def stubAuthorise(retrievals: JsValue): Unit =
    server.stubFor(post(urlEqualTo(authorisePath)).willReturn(okJson(Json.stringify(retrievals))))

  private def stubAuthoriseFailure(reason: String): Unit =
    server.stubFor(
      post(urlEqualTo(authorisePath))
        .willReturn(aResponse().withStatus(UNAUTHORIZED).withHeader("WWW-Authenticate", s"""MDTP detail="$reason""""))
    )

  private def authRetrievals(affinityGroup: AffinityGroup): JsValue =
    Json.obj("internalId" -> "id", "affinityGroup" -> affinityGroup.toString)

  private def stubTrustAuth(identifier: String, response: JsValue): Unit =
    stubForGet(s"/trusts-auth/authorised/$identifier", OK, Json.stringify(response))

  private def actionToTest(identifier: String): AuthenticatedIdentifierAction =
    new AuthenticatedIdentifierAction(
      identifier,
      injector.instanceOf[AuthenticationService],
      injector.instanceOf[AuthConnector]
    )(using
      injector.instanceOf[BodyParsers.Default],
      ExecutionContext.global
    )

  private def statusFor(identifier: String): Int =
    status(new Harness(actionToTest(identifier)).onPageLoad()(fakeRequest))

  "Auth Action" when {

    "the user hasn't logged in" must {

      "return unauthorised" in {
        stubAuthoriseFailure("MissingBearerToken")

        statusFor("1234567890") mustBe UNAUTHORIZED

        server.verify(1, postRequestedFor(urlEqualTo(authorisePath)))
      }
    }

    "the user's session has expired" must {

      "return unauthorised" in {
        stubAuthoriseFailure("BearerTokenExpired")

        statusFor("1234567890") mustBe UNAUTHORIZED

        server.verify(1, postRequestedFor(urlEqualTo(authorisePath)))
      }
    }

    "org user requests a PDF for UTR/URN that they're authenticated to see" must {

      "continue with the request" in {
        stubAuthorise(authRetrievals(AffinityGroup.Organisation))
        stubTrustAuth("2647384758", Json.obj("authorised" -> true))

        statusFor("2647384758") mustBe OK

        server.verify(1, getRequestedFor(urlEqualTo("/trusts-auth/authorised/2647384758")))
      }
    }

    "agent user requests a PDF that they are authenticated to see" must {

      "continue with the request" in {
        stubAuthorise(authRetrievals(AffinityGroup.Agent))
        stubTrustAuth("XTTRUST80837546", Json.obj("authorised" -> true))

        statusFor("XTTRUST80837546") mustBe OK
      }
    }

    "org user requests a PDF for UTR/URN that does not match their enrolment" must {

      "return unauthorised" in {
        stubAuthorise(authRetrievals(AffinityGroup.Organisation))
        stubTrustAuth("XTTRUST80837546", Json.obj("redirectUrl" -> "redirect-url"))

        statusFor("XTTRUST80837546") mustBe UNAUTHORIZED
      }
    }

    "agent org user requests a PDF for UTR/URN that does not match their enrolment" must {

      "return unauthorised" in {
        stubAuthorise(authRetrievals(AffinityGroup.Agent))
        stubTrustAuth("0043748273", Json.obj("redirectUrl" -> "redirect-url"))

        statusFor("0043748273") mustBe UNAUTHORIZED
      }
    }

    "user requests a PDF for UTR/URN that is not a valid identifier" must {

      "return unauthorised without calling auth" in {
        stubAuthorise(authRetrievals(AffinityGroup.Organisation))

        statusFor("84759873598738597397598") mustBe UNAUTHORIZED

        server.verify(0, postRequestedFor(urlEqualTo(authorisePath)))
      }
    }

    "when enrolment details are missing (insufficient enrolment)" must {

      "return unauthorised" in {
        stubAuthorise(Json.obj())

        statusFor("1234567890") mustBe UNAUTHORIZED

        server.verify(0, getRequestedFor(urlPathMatching("/trusts-auth/.*")))
      }
    }
  }

}
