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

package controllers

import com.github.tomakehurst.wiremock.client.WireMock.*
import helpers.ConnectorSpecHelper
import helpers.JsonHelper.getJsonValueFromFile
import models.auditing.Events.*
import models.auditing.ObligedEntityAuditResponseEvent
import org.mongodb.scala.SingleObservableFuture
import org.mongodb.scala.bson.BsonDocument
import org.scalatest.BeforeAndAfterEach
import play.api.inject.bind
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.libs.json.{JsString, JsValue, Json}
import play.api.test.FakeRequest
import play.api.test.Helpers.*
import repositories.NrsLockRepository
import services.LocalDateTimeService
import uk.gov.hmrc.auth.core.AffinityGroup.Organisation
import uk.gov.hmrc.mongo.test.MongoSupport
import utils.NRSJsonBridge.transformForNRS
import utils.NrsRequestMapper

import java.time.LocalDateTime

class PdfControllerLogNRSFalseSpec extends ConnectorSpecHelper, MongoSupport, BeforeAndAfterEach {

  private val identifier: String = "1234567890"
  private val pdfUrl: String     = "/generate-pdf/template/trusts-5mld-1-2-0/signed-pdf"
  private val now: LocalDateTime = LocalDateTime.of(2021, 2, 3, 9, 30)

  override def applicationBuilder(): GuiceApplicationBuilder =
    super
      .applicationBuilder()
      .configure(
        auditingEnabled ++ Seq(
          "mongodb.uri"                                     -> mongoUri,
          "microservice.services.hip.obliged-entities.port" -> server.port(),
          "features.logNRS400ResponseBody"                  -> false
        )*
      )
      .overrides(bind[LocalDateTimeService].toInstance(new LocalDateTimeService {
        override def now: LocalDateTime = PdfControllerLogNRSFalseSpec.this.now
      }))

  override def beforeEach(): Unit = {
    super.beforeEach()
    await(injector.instanceOf[NrsLockRepository].collection.deleteMany(BsonDocument()).toFuture())
    stubAudit()
    server.stubFor(get(urlEqualTo("/generate-pdf/ping")).willReturn(ok()))
  }

  private def stubNrsBadRequest(payload: JsValue): Unit =
    server.stubFor(
      post(urlEqualTo(pdfUrl))
        .withRequestBody(equalToJson(Json.stringify(payload)))
        .willReturn(badRequest().withBody("""[{"message":"Invalid request body"}]"""))
    )

  private def verifyAuditResponse(auditType: String, response: JsValue): Unit =
    verifyAudit(
      auditType,
      Json.toJson(ObligedEntityAuditResponseEvent("internalId", identifier, Organisation, now.toString, response))
    )

  "PdfController" when {
    ".getPdf" when {
      "using IF connector & there is no lock in mongo" must {

        val trustIfsJson: JsValue = getJsonValueFromFile("valid-ifs.json")

        "return an InternalServerError" when {

          "bad request returned from NRS with logging disabled" in {

            val ifController = applicationBuilder()
              .configure("features.hip.obligedEntities" -> false)
              .build()
              .injector
              .instanceOf[PdfController]

            stubForGet(s"/trusts/obliged-entities/UTR/$identifier", OK, Json.stringify(trustIfsJson))
            stubNrsBadRequest(trustIfsJson)

            whenReady(ifController.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAuditResponse(IF_DATA_RECEIVED, trustIfsJson)
              verifyAuditResponse(NRS_ERROR, JsString("""BadRequestResponse("Invalid request body")"""))
            }
          }

        }
      }

      "using HIP connector & there is no lock in mongo" must {

        val trustHipJson: JsValue = getJsonValueFromFile("valid-hip.json").transformForNRS

        "return an InternalServerError" when {

          "bad request returned from NRS with logging disabled" in {

            val hipController = applicationBuilder()
              .configure("features.hip.obligedEntities" -> true)
              .build()
              .injector
              .instanceOf[PdfController]

            stubForGet(
              s"/etmp/RESTAdapter/trustsandestates/obliged-entities/UTR/$identifier",
              OK,
              Json.stringify(getJsonValueFromFile("valid-hip.json"))
            )
            stubNrsBadRequest(NrsRequestMapper.toNrsRequest(trustHipJson))

            whenReady(hipController.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAuditResponse(HIP_DATA_RECEIVED, trustHipJson)
              verifyAuditResponse(NRS_ERROR, JsString("""BadRequestResponse("Invalid request body")"""))
            }
          }

        }
      }
    }
  }

}
