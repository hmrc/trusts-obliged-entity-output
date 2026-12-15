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

package models

import base.SpecBase
import com.github.tomakehurst.wiremock.client.WireMock.{aResponse, get, urlEqualTo}
import helpers.WireMockHelper
import org.scalatest.concurrent.IntegrationPatience
import play.api.http.Status.*
import play.api.libs.ws.WSClient

import scala.concurrent.ExecutionContext

class NrsResponseSpec extends SpecBase, WireMockHelper, IntegrationPatience {

  private given ExecutionContext = ExecutionContext.global

  private val path = "/nrs-response"

  private def responseFor(status: Int): NrsResponse = {
    server.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withStatus(status).withBody("Not found")))
    injector.instanceOf[WSClient].url(s"${server.baseUrl()}$path").get().map(_.body[NrsResponse]).futureValue
  }

  "parseNRS400ResponseBody method" should {

    "remove data within square brackets" in {
      val input          =
        """[
          |{"message":"#/entities/beneficiary/unidentified: 2 schema violations found"},
          |{"message":"#/entities/beneficiary/unidentified/0/beneficiaryDescription: string [INVALID BENEFICIARY DESCRIPTION ***] does not match pattern ^[0-9A-Z{À-˿'}\\- \\u005C&`'^]{1,70}$"},
          |{"message":"#/entities/beneficiary/unidentified/1/beneficiaryDescription: string [INVALID BENEFICIARY DESCRIPTION 2 ***] does not match pattern ^[0-9A-Z{À-˿'}\\- \\u005C&`'^]{1,70}$"}]""".stripMargin
      val expectedResult =
        """"#/entities/beneficiary/unidentified: 2 schema violations found",
          |"#/entities/beneficiary/unidentified/0/beneficiaryDescription: string [OBFUSCATED] does not match pattern ^[0-9A-Z{À-˿'}\\- \\u005C&`'^]{1,70}$",
          |"#/entities/beneficiary/unidentified/1/beneficiaryDescription: string [OBFUSCATED] does not match pattern ^[0-9A-Z{À-˿'}\\- \\u005C&`'^]{1,70}$"""".stripMargin

      val result = NrsResponse.parseNRS400ResponseBody(input)

      result mustBe expectedResult
    }

    "return empty object string when message field is missing" in {
      val input  = """[{"otherField":"value"}]"""
      val result = NrsResponse.parseNRS400ResponseBody(input)

      result mustBe "{}"
    }
  }

  "NrsResponse bodyReadable" should {

    "return NotFoundResponse for NOT_FOUND status" in {
      val result = responseFor(NOT_FOUND)

      result mustBe NotFoundResponse
    }

    "return UnauthorisedResponse for UNAUTHORIZED status" in {
      val result = responseFor(UNAUTHORIZED)

      result mustBe UnauthorisedResponse
    }

    "return ServiceUnavailableResponse for SERVICE_UNAVAILABLE status" in {
      val result = responseFor(SERVICE_UNAVAILABLE)

      result mustBe ServiceUnavailableResponse
    }

    "return InternalServerErrorResponse for unknown status codes" in {
      val result = responseFor(INTERNAL_SERVER_ERROR)

      result mustBe InternalServerErrorResponse
    }
  }

}
