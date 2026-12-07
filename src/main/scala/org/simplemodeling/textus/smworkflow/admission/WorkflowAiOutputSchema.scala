/**
 * @since   Nov. 30, 2026
 * @version Nov. 30, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.Consequence
import org.goldenport.record.Record

/** Workflow-owned description of the structured result sent through the AI SPI. */
private[smworkflow] final class WorkflowAiOutputSchema private (
  val root: WorkflowAiOutputSchema.Shape.ObjectValue,
  private[admission] val _wire_record: Record
)

private[smworkflow] object WorkflowAiOutputSchema {
  final case class FieldName(value: String)
  final case class Literal(value: String)
  final case class Field(name: FieldName, shape: Shape, required: Boolean)
  enum Shape {
    case ObjectValue(fields: Vector[Field], allowAdditionalFields: Boolean)
    case ArrayValue(item: Shape)
    case BoundedArray(item: Shape, maximum: Int)
    case AnyOf(alternatives: Vector[Shape])
    case NullValue
    case Text(values: Vector[Literal])
    case Numeric(integral: Boolean, minimum: Option[BigDecimal], maximum: Option[BigDecimal])
    case BooleanValue
  }

  private[admission] def _read_c(record: Record, diagnostic: Boolean = false): Consequence[WorkflowAiOutputSchema] =
    record.toJsonStringC.flatMap { raw =>
      io.circe.parser.parse(raw).toOption.flatMap(_shape(_, 0, diagnostic)) match {
        case Some(root: Shape.ObjectValue) => Consequence.success(new WorkflowAiOutputSchema(root, record))
        case _ => Consequence.operationIllegal("ai.output.schema", "Invalid workflow AI output schema")
      }
    }

  private def _shape(value: Json, depth: Int, diagnostic: Boolean): Option[Shape] = for {
    obj <- value.asObject if depth <= 32
    shape <- if (diagnostic && obj.keys.toSet == Set("anyOf"))
      obj("anyOf").flatMap(_.asArray).filter(_.nonEmpty).flatMap(values =>
        _sequence(values.map(_shape(_, depth + 1, diagnostic)))).map(Shape.AnyOf.apply)
    else obj("type").flatMap(_.asString).flatMap {
      case "object" if obj.keys.toSet.subsetOf(Set("type", "properties", "required", "additionalProperties")) =>
        for {
          properties <- obj("properties").fold(Some(io.circe.JsonObject.empty))(_.asObject)
          required <- obj("required").fold(Some(Vector.empty[String]))(_strings)
          open <- obj("additionalProperties").fold(Some(true))(_.asBoolean)
          if required == required.distinct && required.forall(properties.contains)
          fields <- _sequence(properties.toVector.map { case (name, schema) =>
            _shape(schema, depth + 1, diagnostic).filter(_ => name.nonEmpty)
              .map(field => Field(FieldName(name), field, required.contains(name)))
          })
        } yield Shape.ObjectValue(fields, open)
      case "array" if obj.keys.toSet == Set("type", "items") =>
        obj("items").flatMap(_shape(_, depth + 1, diagnostic)).map(Shape.ArrayValue.apply)
      case "array" if diagnostic && obj.keys.toSet == Set("type", "items", "maxItems") => for {
        items <- obj("items").flatMap(_shape(_, depth + 1, diagnostic))
        maximum <- obj("maxItems").flatMap(_.asNumber).flatMap(_.toInt).filter(_ >= 0)
      } yield Shape.BoundedArray(items, maximum)
      case "null" if diagnostic && obj.keys.toSet == Set("type") => Some(Shape.NullValue)
      case "string" if obj.keys.toSet.subsetOf(Set("type", "enum")) =>
        obj("enum").fold(Some(Vector.empty[String]))(choices => _strings(choices).filter(v => v.nonEmpty && v == v.distinct))
          .map(v => Shape.Text(v.map(Literal.apply)))
      case kind @ ("integer" | "number") if obj.keys.toSet.subsetOf(Set("type", "minimum", "maximum")) => for {
        minimum <- obj("minimum").fold(Some(Option.empty[BigDecimal]))(_.asNumber.flatMap(_.toBigDecimal).map(Some(_)))
        maximum <- obj("maximum").fold(Some(Option.empty[BigDecimal]))(_.asNumber.flatMap(_.toBigDecimal).map(Some(_)))
        if minimum.forall(n => maximum.forall(_ >= n))
      } yield Shape.Numeric(kind == "integer", minimum, maximum)
      case "boolean" if obj.keys.toSet == Set("type") => Some(Shape.BooleanValue)
      case _ => None
    }
  } yield shape

  private def _strings(value: Json): Option[Vector[String]] =
    value.asArray.flatMap(items => _sequence(items.map(_.asString)))

  private def _sequence[A](items: Vector[Option[A]]): Option[Vector[A]] =
    Option.when(items.forall(_.nonEmpty))(items.flatten)
}
