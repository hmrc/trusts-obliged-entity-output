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
import helpers.JsonHelper.*
import models.*
import play.api.http.Status.OK
import play.api.libs.json.{JsValue, Json}
import services.TrustDataService
import utils.NRSJsonBridge.transformForNRS

class TrustDataServiceSpec extends ConnectorSpecHelper {

  private val identifier: Identifier = UTR("2134514321")
  private val json: JsValue          = getJsonValueFromFile("nrs-request-body.json")
  private val hipJson: JsValue       = getJsonValueFromFile("valid-hip.json")

  private val ifsUrl = s"/trusts/obliged-entities/$identifier/${identifier.value}"
  private val hipUrl = s"/etmp/RESTAdapter/trustsandestates/obliged-entities/$identifier/${identifier.value}"

  private def service(useHip: Boolean): TrustDataService =
    applicationBuilder()
      .configure(
        "microservice.services.hip.obliged-entities.port" -> server.port(),
        "features.hip.obligedEntities"                    -> useHip
      )
      .build()
      .injector
      .instanceOf[TrustDataService]

  "TrustDataService" when {

    "features.hip.obligedEntities is false" must {

      "delegate to the IFS connector" in {
        stubForGet(ifsUrl, OK, Json.stringify(json))

        service(useHip = false).getTrustJson(identifier).futureValue mustBe SuccessfulIfsTrustDataResponse(json)

        server.verify(1, getRequestedFor(urlEqualTo(ifsUrl)))
        server.verify(0, getRequestedFor(urlEqualTo(hipUrl)))
      }
    }

    "features.hip.obligedEntities is true" must {

      "delegate to the HIP connector" in {
        stubForGet(hipUrl, OK, Json.stringify(hipJson))

        service(useHip = true).getTrustJson(identifier).futureValue mustBe
          SuccessfulHipTrustDataResponse(hipJson.transformForNRS)

        server.verify(1, getRequestedFor(urlEqualTo(hipUrl)))
        server.verify(0, getRequestedFor(urlEqualTo(ifsUrl)))
      }
    }
  }

}
