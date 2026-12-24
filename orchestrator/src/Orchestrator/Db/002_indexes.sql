-- Las leen el dashboard cada segundo y el ritmo; una excavación larga deja cientos de miles de muestras.
CREATE INDEX metric_samples_sampled ON metric_samples (sampled_at);
CREATE INDEX metric_samples_assignment ON metric_samples (assignment_id);
CREATE INDEX events_project_kind ON events (project_id, kind, id);
