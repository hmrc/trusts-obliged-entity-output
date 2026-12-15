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

import base.SpecBase
import models.NrsLock
import org.mongodb.scala.SingleObservableFuture
import org.mongodb.scala.bson.BsonDocument
import org.scalatest.BeforeAndAfterEach
import play.api.http.Status.OK
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.libs.json.JsBoolean
import play.api.mvc.Result
import play.api.test.FakeRequest
import play.api.test.Helpers.{await, contentAsJson, defaultAwaitTimeout, status}
import repositories.NrsLockRepository
import uk.gov.hmrc.mongo.test.MongoSupport

import scala.concurrent.Future

class NrsLockControllerSpec extends SpecBase, MongoSupport, BeforeAndAfterEach {

  override def applicationBuilder(): GuiceApplicationBuilder =
    super.applicationBuilder().configure("mongodb.uri" -> mongoUri)

  private val identifier: String = "1234567890"
  private val internalId: String = "internalId"

  private val controller: NrsLockController = injector.instanceOf[NrsLockController]
  private val repository: NrsLockRepository = injector.instanceOf[NrsLockRepository]

  override def beforeEach(): Unit = {
    super.beforeEach()
    await(repository.collection.deleteMany(BsonDocument()).toFuture())
  }

  "NrsLockController" when {
    ".getLockStatus" when {

      "locked" must {
        "return true" in {

          await(repository.setLock(NrsLock.build(internalId, identifier, locked = true)))

          val result: Future[Result] = controller.getLockStatus(identifier)(FakeRequest())

          status(result) mustBe OK

          contentAsJson(result) mustEqual JsBoolean(true)
        }
      }

      "unlocked" must {
        "return false" in {

          await(repository.setLock(NrsLock.build(internalId, identifier, locked = false)))

          val result: Future[Result] = controller.getLockStatus(identifier)(FakeRequest())

          status(result) mustBe OK

          contentAsJson(result) mustEqual JsBoolean(false)
        }
      }

      "no lock" must {
        "return false" in {

          val result: Future[Result] = controller.getLockStatus(identifier)(FakeRequest())

          status(result) mustBe OK

          contentAsJson(result) mustEqual JsBoolean(false)
        }
      }
    }
  }

}
