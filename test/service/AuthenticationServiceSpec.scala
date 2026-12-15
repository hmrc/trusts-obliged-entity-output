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

package service

import com.github.tomakehurst.wiremock.client.WireMock.{getRequestedFor, urlEqualTo}
import helpers.ConnectorSpecHelper
import models.UTR
import models.requests.IdentifierRequest
import org.scalatest.EitherValues
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.libs.json.Json
import play.api.mvc.AnyContent
import play.api.test.FakeRequest
import play.api.test.Helpers.*
import services.AuthenticationService
import uk.gov.hmrc.auth.core.AffinityGroup.Organisation

class AuthenticationServiceSpec extends ConnectorSpecHelper, EitherValues {

  private val utr = "0987654321"

  private val authorisedUrl = s"/trusts-auth/authorised/$utr"

  private given request: IdentifierRequest[AnyContent] =
    IdentifierRequest[AnyContent](FakeRequest(), "internalId", UTR(utr), "sessionId", Organisation)

  override def applicationBuilder(): GuiceApplicationBuilder =
    super.applicationBuilder().configure("microservice.services.trusts-auth.port" -> server.port())

  private lazy val service: AuthenticationService = injector.instanceOf[AuthenticationService]

  "invoking authenticateForIdentifier" when {

    "user is authenticated" must {
      "return the data request" in {
        stubForGet(authorisedUrl, OK, Json.stringify(Json.obj("authorised" -> true)))

        service.authenticateForIdentifier[AnyContent](utr).futureValue.value mustBe request

        server.verify(1, getRequestedFor(urlEqualTo(authorisedUrl)))
      }
    }

    "user requires additional action" must {

      "return unauthorised" in {
        stubForGet(authorisedUrl, OK, Json.stringify(Json.obj("redirectUrl" -> "some-url")))

        service.authenticateForIdentifier[AnyContent](utr).futureValue.left.value.header.status mustBe UNAUTHORIZED
      }
    }

    "an internal server error is returned" must {

      "return an internal server error result" in {
        stubForGet(authorisedUrl, INTERNAL_SERVER_ERROR)

        service.authenticateForIdentifier[AnyContent](utr).futureValue.left.value.header.status mustBe
          INTERNAL_SERVER_ERROR
      }
    }

  }

}
