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

package de.thatscalaguy.zustellix.osci.internal

import cats.data.NonEmptyList
import cats.effect.Sync
import cats.syntax.all.*
import de.thatscalaguy.zustellix.dvdv.DvdvClient
import de.thatscalaguy.zustellix.dvdv.model.{Certificate as DvdvCert, OrganizationKey, ServiceElementInfo, ServiceElementType}
import de.thatscalaguy.zustellix.osci.{OsciConfig, OsciError}

import java.io.ByteArrayInputStream
import java.net.URI
import java.security.cert.{CertificateFactory, X509Certificate}
import java.util.Base64

trait AgsResolver[F[_]] {
  def resolve(recipient: OrganizationKey): F[OsciRoute]
}

object AgsResolver {

  def apply[F[_]: Sync](dvdv: DvdvClient[F], config: OsciConfig): AgsResolver[F] =
    new AgsResolver[F] {

      def resolve(recipient: OrganizationKey): F[OsciRoute] =
        dvdv.findServiceDescription(recipient, config.serviceUri).flatMap {
          case None =>
            Sync[F].raiseError(OsciError.RecipientNotInDvdv(recipient, config.serviceUri))
          case Some(svc) =>
            buildRoute(recipient, svc.serviceElements.getOrElse(Nil))
        }

      private def buildRoute(recipient: OrganizationKey, elems: List[ServiceElementInfo]): F[OsciRoute] = {
        // More than one candidate: the configured selector picks one, or the
        // route is ambiguous. The selector is user code, so a throw becomes an OsciError.
        def pick(t: ServiceElementType, many: NonEmptyList[ServiceElementInfo]): F[ServiceElementInfo] =
          Sync[F]
            .delay(config.elementSelector.select(recipient, t, many))
            .adaptError { case e => OsciError.Config(s"elementSelector failed for '$t': ${e.getMessage}") }
            .flatMap {
              case Some(e) if many.toList.contains(e) => Sync[F].pure(e)
              case _ => Sync[F].raiseError(OsciError.AmbiguousServiceElement(recipient, t.toString, many.size))
            }

        def find(t: ServiceElementType): F[ServiceElementInfo] =
          elems.filter(_.serviceElementType.contains(t)) match {
            case e :: Nil => Sync[F].pure(e)
            case Nil      => Sync[F].raiseError(OsciError.ServiceElementMissing(recipient, t.toString))
            case h :: t2  => pick(t, NonEmptyList(h, t2))
          }

        // An element's content-encryption cert is its inline cipher cert; if
        // absent, the one standalone CIPHER_CERTIFICATE element carrying the
        // *same* serviceElementDescriptionName is the fallback (matched by
        // name+type, never "first of type"). A missing or blank name has no
        // fallback, or two unnamed elements would match each other. Applies to
        // OSCI_ADDRESSEE and OSCI_INTERMEDIARY alike.
        def cipherCertFor(e: ServiceElementInfo): F[Option[DvdvCert]] =
          e.cipherCertificate match {
            case some @ Some(_) => Sync[F].pure(some)
            case None =>
              nameOf(e).fold(Sync[F].pure(Option.empty[DvdvCert])) { name =>
                elems.filter(c =>
                  c.serviceElementType.contains(ServiceElementType.CIPHER_CERTIFICATE) &&
                    nameOf(c).contains(name)
                ) match {
                  case Nil      => Sync[F].pure(None)
                  case c :: Nil => Sync[F].pure(c.cipherCertificate)
                  case h :: t   => pick(ServiceElementType.CIPHER_CERTIFICATE, NonEmptyList(h, t))
                                     .map(_.cipherCertificate)
                }
              }
          }

        for {
          addr       <- find(ServiceElementType.OSCI_ADDRESSEE)
          intm       <- find(ServiceElementType.OSCI_INTERMEDIARY)
          addrUri    <- requireUri(recipient, "OSCI_ADDRESSEE", addr)
          intUri     <- requireUri(recipient, "OSCI_INTERMEDIARY", intm)
          addrCipher <- cipherCertFor(addr).flatMap(requireCipherCert(recipient, "OSCI_ADDRESSEE", _))
          intCipher  <- cipherCertFor(intm).flatMap(requireCipherCert(recipient, "OSCI_INTERMEDIARY", _))
          addrSig    <- addr.signatureCertificate.traverse(c =>
                          decodeCert(c).adaptError(t => OsciError.Certificate(t))
                        )
        }
        yield OsciRoute(addrUri, addrCipher, addrSig, intUri, intCipher)
      }

      private def nameOf(e: ServiceElementInfo): Option[String] =
        e.serviceElementDescriptionName.map(_.trim).filter(_.nonEmpty)

      private def requireUri(recipient: OrganizationKey, kind: String, e: ServiceElementInfo): F[URI] =
        e.serviceElementUri.map(_.trim).filter(_.nonEmpty) match {
          case Some(s) => parseUri(s)
          case None    => Sync[F].raiseError[URI](OsciError.ServiceElementMissing(recipient, kind))
        }

      private def requireCipherCert(recipient: OrganizationKey, kind: String, c: Option[DvdvCert]): F[X509Certificate] =
        c match {
          case Some(cert) => decodeCert(cert).adaptError(t => OsciError.Certificate(t))
          case None       => Sync[F].raiseError[X509Certificate](
                               OsciError.RecipientCertMissing(recipient, kind)
                             )
        }

      private def parseUri(s: String): F[URI] =
        Sync[F].delay(URI.create(s)).adaptError {
          case e: IllegalArgumentException => OsciError.Config(s"Invalid URI '$s': ${e.getMessage}")
        }

      private def decodeCert(c: DvdvCert): F[X509Certificate] =
        Sync[F].blocking {
          val b64 = c.content.getOrElse(
            throw new IllegalArgumentException("DVDV certificate has no `content` field")
          )
          val der = Base64.getDecoder.decode(b64)
          val cf  = CertificateFactory.getInstance("X.509")
          cf.generateCertificate(new ByteArrayInputStream(der)).asInstanceOf[X509Certificate]
        }
    }
}
