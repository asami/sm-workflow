package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Codec, Decoder, Encoder}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveCodec, deriveEncoder}
import domain.statemachine.workflow.{StateMachineWorkflowAbi as Workflow}
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{Configuration, DeliveryConfiguration}

/** Structural codecs used by retained JSON records that previously relied on automatic derivation. */
private[smworkflow] object WorkflowStructuralJsonCodecs {
  private given workflowSourceIdentityEncoder: Encoder[Workflow.SourceIdentity] = deriveEncoder
  private given workflowOperationEncoder: Encoder[Workflow.Operation] = deriveEncoder
  private given workflowActionEncoder: Encoder[Workflow.Action] = deriveEncoder
  private given workflowRequiredOperationEncoder: Encoder[Workflow.WorkflowRequiredOperationDescriptor] = deriveEncoder
  given stateMachineWorkflowDescriptorEncoder: Encoder[Workflow.WorkflowDescriptor] = deriveEncoder
  given contextReferenceCodec: Codec.AsObject[ContextReference] = deriveCodec[ContextReference]
  private given Codec[DeliveryConfiguration] = Codec.from(Decoder.derived[DeliveryConfiguration], Encoder.AsObject.derived[DeliveryConfiguration])
  given persistenceConfigurationCodec: Codec.AsObject[Configuration] = deriveCodec[Configuration]
}
