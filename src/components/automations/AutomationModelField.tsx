import { approvalModeFor, modelSwitchNeedsAsk } from "../../../shared/approval-mode";
import { configuredModelInstances, engineDisplayName } from "@/lib/engine-rail";
import { t } from "@/lib/i18n";
import { modelChoices } from "@/lib/model-choices";
import type { Bot, InstanceInfo, ModelSelection } from "@/state/store";
import { Select } from "../Select";

const modelKey = ({ instanceId, model, variant }: ModelSelection) => JSON.stringify([instanceId, model, variant]);

export function AutomationModelField({ bot, instances, value, onChange }: {
  bot: Bot;
  instances: readonly InstanceInfo[];
  value: ModelSelection | null;
  onChange: (selection: ModelSelection | null) => void;
}) {
  const currentInstance = instances.find((instance) => instance.instanceId === bot.modelSelection.instanceId);
  const groups = configuredModelInstances(instances, currentInstance?.instanceId)
    .filter((instance) => !instance.policy && !modelSwitchNeedsAsk(approvalModeFor(bot), currentInstance?.driverKind, instance.driverKind))
    .map((instance) => ({
      instance,
      options: modelChoices(instance, instance.models.options).map((option) => ({
        label: option.label,
        selection: {
          instanceId: instance.instanceId,
          model: option.nativeModel ?? option.id,
          ...(option.variant === undefined ? {} : { variant: option.variant }),
        },
      })),
    }))
    .filter(({ options }) => options.length);
  const options = new Map(groups.flatMap((group) => group.options.map(({ selection }) => [modelKey(selection), selection] as const)));
  const selected = value ? modelKey(value) : "";

  return (
    <label className="block min-w-0">
      <span className="mb-2 block text-[13px] font-medium text-ink">{t("automations.model.label")}</span>
      <Select className="w-full" value={selected} onChange={(event) => onChange(options.get(event.target.value) ?? null)}>
        <option value="">{t("automations.model.botDefault")}</option>
        {value && !options.has(selected) && <option value={selected}>{value.model}{value.variant && ` · ${value.variant}`}</option>}
        {groups.map(({ instance, options }) => (
          <optgroup key={instance.instanceId} label={engineDisplayName(instance)}>
            {options.map(({ label, selection }) => <option key={modelKey(selection)} value={modelKey(selection)}>{label}</option>)}
          </optgroup>
        ))}
      </Select>
    </label>
  );
}
