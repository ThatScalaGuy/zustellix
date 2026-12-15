/*
 * Copyright 2026 ThatScalaGuy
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

package de.thatscalaguy.zustellix.osci

import cats.data.NonEmptyList
import de.thatscalaguy.zustellix.dvdv.model.{OrganizationKey, ServiceElementInfo, ServiceElementType}

/** Picks one service element when the DVDV service description of `recipient`
  * holds more than one candidate of `kind`: `OSCI_ADDRESSEE`,
  * `OSCI_INTERMEDIARY`, or the standalone `CIPHER_CERTIFICATE` elements that
  * share the description name of an element without an inline cipher cert.
  *
  * Called only when there are at least two candidates. Return one of
  * `candidates`, or `None` to fail with [[OsciError.AmbiguousServiceElement]].
  * An element that is not one of `candidates` fails the same way.
  */
trait ServiceElementSelector {
  def select(
      recipient:  OrganizationKey,
      kind:       ServiceElementType,
      candidates: NonEmptyList[ServiceElementInfo]
  ): Option[ServiceElementInfo]
}

object ServiceElementSelector {

  /** Never picks: an ambiguous description fails with
    * [[OsciError.AmbiguousServiceElement]]. The default.
    */
  val Strict: ServiceElementSelector = (_, _, _) => None

  /** Picks the first candidate in the order DVDV returned them. */
  val First: ServiceElementSelector = (_, _, candidates) => Some(candidates.head)
}
