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

import de.thatscalaguy.zustellix.dvdv.model.OrganizationKey

sealed abstract class OsciError(msg: String, cause: Throwable | Null = null)
    extends RuntimeException(msg, cause)

object OsciError {

  final case class UnknownTenant(id: TenantId)
      extends OsciError(s"Unknown tenant: ${id.value}")

  /** `input` is not a well-formed AGS (exactly 8 digits) — raised by the
   *  [[Ags]] smart constructors, never by a lookup.
   */
  final case class InvalidAgs(input: String)
      extends OsciError(s"Invalid AGS '$input': expected exactly 8 digits")

  final case class RecipientNotInDvdv(recipient: OrganizationKey, serviceUri: String)
      extends OsciError(
        s"Recipient '${recipient.value}' has no service registered for '$serviceUri' in DVDV"
      )

  /** The service description resolved for `recipient` carries no cipher
   *  certificate for the `kind` service element (`OSCI_ADDRESSEE` or
   *  `OSCI_INTERMEDIARY`).
   */
  final case class RecipientCertMissing(recipient: OrganizationKey, kind: String)
      extends OsciError(
        s"DVDV service description for '${recipient.value}' has no cipher certificate for '$kind'"
      )

  /** The service description resolved for `recipient` has no usable service
   *  element of type `kind` (`OSCI_ADDRESSEE` or `OSCI_INTERMEDIARY`): the
   *  element is absent, or present without a non-blank `serviceElementUri`.
   */
  final case class ServiceElementMissing(recipient: OrganizationKey, kind: String)
      extends OsciError(
        s"DVDV service description for '${recipient.value}' has no usable service element of type '$kind'"
      )

  /** The service description resolved for `recipient` has `count` (> 1)
   *  service elements of type `kind`, so the route is not unique, and
   *  [[OsciConfig.elementSelector]] picked none of them. For
   *  `CIPHER_CERTIFICATE` it counts the standalone cipher elements that share
   *  the description name of an element without an inline cipher cert.
   */
  final case class AmbiguousServiceElement(recipient: OrganizationKey, kind: String, count: Int)
      extends OsciError(
        s"DVDV service description for '${recipient.value}' has $count service elements of type '$kind', expected exactly one"
      )

  final case class OsciTransport(cause: Throwable)
      extends OsciError("OSCI transport failure", cause)

  /** OSCI returned an error-class (`9xxx`) feedback code. `messageId` is the
   *  intermediary-issued message id when one was already assigned before the
   *  failure (i.e. `GetMessageId` succeeded and the delivery itself failed);
   *  `None` when the failure happened before an id existed.
   */
  final case class OsciResponse(
      code:      String,
      detail:    String,
      messageId: Option[String] = None
  ) extends OsciError(s"OSCI response error [$code]: $detail")

  final case class NoSuchMessage(messageId: String)
      extends OsciError(s"No delivery found for messageId '$messageId'")

  /** `fetch(messageId)` got a response whose message id names a different
   *  delivery — the intermediary answered for the wrong message. Raised
   *  before the response content is decrypted or verified: the fetch is the
   *  acknowledgement (see [[OsciMailbox]]), so proceeding under the requested
   *  id would acknowledge/process the wrong delivery.
   */
  final case class MessageIdMismatch(requested: String, returned: String)
      extends OsciError(
        s"FetchDelivery for messageId '$requested' returned a delivery with messageId '$returned'"
      )

  /** Received content carries no author signature and the policy is
   *  [[ContentSignaturePolicy.Require]]. `messageId` identifies the affected
   *  message when one is known at that point.
   */
  final case class UnsignedContent(messageId: Option[String] = None)
      extends OsciError("OSCI content is not signed but the policy requires a content signature")

  /** The author's content signature on received content failed verification.
   *  Raised regardless of the configured [[ContentSignaturePolicy]] — a
   *  broken signature is never tolerated.
   */
  final case class InvalidContentSignature(
      messageId: Option[String] = None,
      cause:     Throwable | Null = null
  ) extends OsciError("OSCI content signature verification failed", cause)

  final case class Certificate(cause: Throwable)
      extends OsciError("Certificate / key error", cause)

  /** Raised by [[OsciFacade.fromConfigs]] when building one tenant's client
   *  fails during resource acquisition. The facade is all-or-nothing, so this
   *  fails the whole resource, but it names the offending tenant.
   */
  final case class TenantInitFailed(id: TenantId, cause: Throwable)
      extends OsciError(s"Tenant '${id.value}' failed to initialise: ${cause.getMessage}", cause)

  final case class Config(reason: String)
      extends OsciError(s"Configuration error: $reason")
}
