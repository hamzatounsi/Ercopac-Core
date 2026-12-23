package com.ercopac.ercopac_tracker.fourd.service;

import com.ercopac.ercopac_tracker.fourd.config.FourDPlanningProperties;
import com.ercopac.ercopac_tracker.fourd.domain.*;
import com.ercopac.ercopac_tracker.fourd.dto.FourDDtos.*;
import com.ercopac.ercopac_tracker.fourd.repository.ModelComponentRepository;
import com.ercopac.ercopac_tracker.fourd.repository.Project3DModelRepository;
import com.ercopac.ercopac_tracker.fourd.repository.TaskComponentAssignmentRepository;
import com.ercopac.ercopac_tracker.projects.domain.Project;
import com.ercopac.ercopac_tracker.projects.service.ProjectAccessService;
import com.ercopac.ercopac_tracker.security.SecurityUtils;
import com.ercopac.ercopac_tracker.tasks.domain.ProjectTask;
import com.ercopac.ercopac_tracker.tasks.repository.ProjectTaskRepository;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 4D Planning: CAD model versions of a project, their assembly tree and the links between model
 * components and existing Gantt tasks. Every operation is scoped to a project the current user may
 * access, inside the user's own organisation.
 */
@Service
public class FourDPlanningService {

    private static final Pattern COMPONENT_KEY = Pattern.compile("[A-Za-z0-9._:/#-]{1,512}");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}]");
    private static final int MAX_KEYS_PER_REQUEST = 50_000;
    private static final int IN_CHUNK = 1000;

    private final FourDPlanningProperties properties;
    private final Project3DModelRepository modelRepository;
    private final ModelComponentRepository componentRepository;
    private final TaskComponentAssignmentRepository assignmentRepository;
    private final ModelComponentBulkWriter bulkWriter;
    private final CadFileStorage storage;
    private final ProjectAccessService projectAccessService;
    private final ProjectTaskRepository taskRepository;
    private final UserRepository userRepository;
    private final SecurityUtils securityUtils;

    public FourDPlanningService(FourDPlanningProperties properties,
                                Project3DModelRepository modelRepository,
                                ModelComponentRepository componentRepository,
                                TaskComponentAssignmentRepository assignmentRepository,
                                ModelComponentBulkWriter bulkWriter,
                                CadFileStorage storage,
                                ProjectAccessService projectAccessService,
                                ProjectTaskRepository taskRepository,
                                UserRepository userRepository,
                                SecurityUtils securityUtils) {
        this.properties = properties;
        this.modelRepository = modelRepository;
        this.componentRepository = componentRepository;
        this.assignmentRepository = assignmentRepository;
        this.bulkWriter = bulkWriter;
        this.storage = storage;
        this.projectAccessService = projectAccessService;
        this.taskRepository = taskRepository;
        this.userRepository = userRepository;
        this.securityUtils = securityUtils;
    }

    /** Tenant and project scope of a request. */
    record Scope(Long organisationId, Long projectId) {
    }

    // ------------------------------------------------------------------ configuration

    public FourDConfigDto config() {
        return new FourDConfigDto(properties.isEnabled(),
                properties.isEnabled() ? properties.getMaxUploadBytes() : 0,
                properties.isEnabled() ? List.of(".stp", ".step", ".glb") : List.of());
    }

    // ------------------------------------------------------------------ models

    @Transactional(readOnly = true)
    public List<ModelDto> listModels(Long projectId) {
        Scope scope = scope(projectId);
        return modelRepository.findByProjectIdAndOrganisationIdOrderByVersionNumberDesc(scope.projectId(), scope.organisationId())
                .stream().map(this::toDto).toList();
    }

    @Transactional
    public ModelDto upload(Long projectId, MultipartFile file) {
        Scope scope = scope(projectId);
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A non-empty CAD file is required.");
        }
        if (file.getSize() > properties.getMaxUploadBytes()) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "The CAD file exceeds the maximum size of "
                    + properties.getMaxUploadBytes() / (1024 * 1024) + " MB.");
        }
        String originalName = sanitizeFileName(file.getOriginalFilename());
        CadFileFormat format = CadFileFormat.fromFileName(originalName).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only .stp, .step and .glb files are accepted."));

        // Unfinished uploads of this project are superseded by the new one.
        for (Project3DModel stale : modelRepository.findByProjectIdAndOrganisationIdOrderByVersionNumberDesc(
                scope.projectId(), scope.organisationId())) {
            if (stale.getStatus() == ModelStatus.PROCESSING) removeVersion(stale);
        }

        CadFileStorage.StoredFile stored = storage.store(file, format, scope.organisationId(), scope.projectId());
        Project3DModel model = new Project3DModel();
        model.setOrganisationId(scope.organisationId());
        model.setProjectId(scope.projectId());
        model.setVersionNumber(modelRepository.findMaxVersionNumber(scope.projectId()) + 1);
        model.setStatus(ModelStatus.PROCESSING);
        model.setActive(false);
        model.setOriginalFileName(originalName);
        model.setStoragePath(stored.relativePath());
        model.setFileFormat(format);
        model.setFileSize(stored.size());
        model.setSha256(stored.sha256());
        model.setUploadedAt(LocalDateTime.now());
        Long userId = securityUtils.getCurrentUserId();
        model.setUploadedById(userId);
        model.setUploadedByName(userRepository.findById(userId).map(u -> u.getFullName()).orElse(null));
        try {
            return toDto(modelRepository.save(model));
        } catch (RuntimeException e) {
            storage.delete(stored.relativePath());
            throw e;
        }
    }

    /**
     * Stores the assembly tree the browser parsed from a freshly uploaded version, makes that
     * version the active one and carries the assignments of the previous active version over to
     * components with the same name path.
     */
    @Transactional
    public ProcessedModelDto storeComponentTree(Long projectId, Long modelId, ComponentTreeRequest request) {
        Scope scope = scope(projectId);
        Project3DModel model = requireModel(scope, modelId);
        if (model.getStatus() != ModelStatus.PROCESSING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The component tree of this model version is already stored.");
        }
        List<ModelComponentBulkWriter.Row> rows = validateTree(request);
        bulkWriter.insert(model.getId(), scope.organisationId(), rows);

        List<Project3DModel> previous = modelRepository.findByProjectIdAndOrganisationIdAndActiveTrue(
                scope.projectId(), scope.organisationId());
        int carried = 0;
        int dropped = 0;
        if (!previous.isEmpty()) {
            Map<String, Long> newIds = new HashMap<>();
            for (Object[] row : componentRepository.findIdAndNamePathByModelId(model.getId())) {
                newIds.putIfAbsent((String) row[1], (Long) row[0]);
            }
            Set<Long> liveTasks = projectTaskIds(scope);
            for (Project3DModel old : previous) {
                for (TaskComponentAssignment a : assignmentRepository.findWithComponentByModel(old.getId(), scope.organisationId())) {
                    Long componentId = newIds.get(a.getComponent().getNamePath());
                    if (componentId == null || !liveTasks.contains(a.getTaskId())) {
                        dropped++;
                        continue;
                    }
                    newIds.remove(a.getComponent().getNamePath());
                    assignmentRepository.save(newAssignment(scope, model, componentRepository.getReferenceById(componentId), a.getTaskId()));
                    carried++;
                }
                old.setActive(false);
                old.setStatus(ModelStatus.ARCHIVED);
            }
        }
        model.setStatus(ModelStatus.READY);
        model.setActive(true);
        model.setComponentCount(rows.size());
        model.setLengthUnit(truncate(clean(request.lengthUnit()), 20));
        model.setProcessedAt(LocalDateTime.now());
        return new ProcessedModelDto(toDto(model), carried, dropped);
    }

    /** The stored file of a model version, for the viewer. */
    @Transactional(readOnly = true)
    public ModelFile file(Long projectId, Long modelId) {
        Scope scope = scope(projectId);
        Project3DModel model = requireModel(scope, modelId);
        Path path = storage.resolve(model.getStoragePath());
        if (!Files.isRegularFile(path)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "The CAD file is missing from storage.");
        return new ModelFile(path, model.getOriginalFileName(), model.getFileFormat(), model.getFileSize());
    }

    public record ModelFile(Path path, String fileName, CadFileFormat format, long size) {
    }

    /** Deletes a version with its components, assignments and file; the newest archived version becomes active again. */
    @Transactional
    public void deleteModel(Long projectId, Long modelId) {
        Scope scope = scope(projectId);
        Project3DModel model = requireModel(scope, modelId);
        boolean wasActive = model.isActive();
        removeVersion(model);
        if (wasActive) {
            modelRepository.findFirstByProjectIdAndOrganisationIdAndStatusOrderByVersionNumberDesc(
                    scope.projectId(), scope.organisationId(), ModelStatus.ARCHIVED).ifPresent(previous -> {
                previous.setStatus(ModelStatus.READY);
                previous.setActive(true);
            });
        }
    }

    private void removeVersion(Project3DModel model) {
        assignmentRepository.deleteByModelId(model.getId());
        componentRepository.deleteByModelId(model.getId());
        modelRepository.delete(model);
        modelRepository.flush();
        storage.delete(model.getStoragePath());
    }

    // ------------------------------------------------------------------ assignments

    @Transactional
    public List<AssignmentDto> listAssignments(Long projectId, Long modelId) {
        Scope scope = scope(projectId);
        Project3DModel model = requireModel(scope, modelId);
        Map<Long, ProjectTask> tasks = projectTasks(scope);
        List<AssignmentDto> out = new ArrayList<>();
        List<TaskComponentAssignment> orphans = new ArrayList<>();
        for (TaskComponentAssignment a : assignmentRepository.findWithComponentByModel(model.getId(), scope.organisationId())) {
            ProjectTask task = tasks.get(a.getTaskId());
            if (task == null) {
                orphans.add(a); // the task was deleted in the Gantt
                continue;
            }
            out.add(toDto(a, task));
        }
        if (!orphans.isEmpty()) assignmentRepository.deleteAll(orphans);
        return out;
    }

    /** Assigns components to a task; components already assigned to another task move to this one. */
    @Transactional
    public List<AssignmentDto> assign(Long projectId, Long modelId, AssignRequest request) {
        Scope scope = scope(projectId);
        Project3DModel model = requireEditableModel(scope, modelId);
        if (request == null || request.taskId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A task is required.");
        }
        ProjectTask task = taskRepository.findById(request.taskId())
                .filter(t -> scope.projectId().equals(t.getProjectId()) && scope.organisationId().equals(t.getOrganisationId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "The task does not belong to this project."));
        List<ModelComponent> components = requireComponents(model, request.componentKeys());

        Map<Long, TaskComponentAssignment> existing = existingAssignments(model, components);
        List<TaskComponentAssignment> toSave = new ArrayList<>();
        for (ModelComponent component : components) {
            TaskComponentAssignment a = existing.get(component.getId());
            if (a == null) a = newAssignment(scope, model, component, task.getId());
            a.setTaskId(task.getId());
            a.setAssignedById(securityUtils.getCurrentUserId());
            a.setAssignedAt(LocalDateTime.now());
            toSave.add(a);
        }
        return assignmentRepository.saveAll(toSave).stream().map(a -> toDto(a, task)).toList();
    }

    @Transactional
    public int unassign(Long projectId, Long modelId, UnassignRequest request) {
        Scope scope = scope(projectId);
        Project3DModel model = requireEditableModel(scope, modelId);
        List<ModelComponent> components = requireComponents(model, request == null ? null : request.componentKeys());
        Collection<TaskComponentAssignment> existing = existingAssignments(model, components).values();
        assignmentRepository.deleteAll(existing);
        return existing.size();
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Enforces the feature switch, the organisation boundary and the project access rule (a
     * Project Manager only on their own projects). Platform users have no organisation and never see
     * tenant CAD data.
     */
    Scope scope(Long projectId) {
        properties.requireEnabled();
        if (securityUtils.isPlatformUser()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "4D Planning is available to organisation members only.");
        }
        Long organisationId = securityUtils.getCurrentOrganisationId();
        Project project;
        try {
            project = projectAccessService.getAccessibleProject(projectId);
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found.");
        }
        if (project.getOrganisation() == null || !organisationId.equals(project.getOrganisation().getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found.");
        }
        return new Scope(organisationId, project.getId());
    }

    private Project3DModel requireModel(Scope scope, Long modelId) {
        return modelRepository.findByIdAndProjectIdAndOrganisationId(modelId, scope.projectId(), scope.organisationId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Model not found."));
    }

    private Project3DModel requireEditableModel(Scope scope, Long modelId) {
        Project3DModel model = requireModel(scope, modelId);
        if (model.getStatus() != ModelStatus.READY || !model.isActive()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Only the active, processed model version accepts task assignments.");
        }
        return model;
    }

    private List<ModelComponent> requireComponents(Project3DModel model, List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select at least one component.");
        }
        Set<String> unique = new LinkedHashSet<>(keys);
        if (unique.size() > MAX_KEYS_PER_REQUEST) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many components in one request.");
        }
        List<String> all = new ArrayList<>(unique);
        List<ModelComponent> found = new ArrayList<>(all.size());
        for (int from = 0; from < all.size(); from += IN_CHUNK) {
            found.addAll(componentRepository.findByModel_IdAndComponentKeyIn(model.getId(),
                    all.subList(from, Math.min(all.size(), from + IN_CHUNK))));
        }
        if (found.size() != unique.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Some components do not belong to this model version. Reload the model and try again.");
        }
        return found;
    }

    private Map<Long, TaskComponentAssignment> existingAssignments(Project3DModel model, List<ModelComponent> components) {
        List<Long> ids = components.stream().map(ModelComponent::getId).toList();
        Map<Long, TaskComponentAssignment> out = new HashMap<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            for (TaskComponentAssignment a : assignmentRepository.findByModel_IdAndComponent_IdIn(model.getId(),
                    ids.subList(from, Math.min(ids.size(), from + IN_CHUNK)))) {
                out.put(a.getComponent().getId(), a);
            }
        }
        return out;
    }

    private TaskComponentAssignment newAssignment(Scope scope, Project3DModel model, ModelComponent component, Long taskId) {
        TaskComponentAssignment a = new TaskComponentAssignment();
        a.setOrganisationId(scope.organisationId());
        a.setProjectId(scope.projectId());
        a.setModel(model);
        a.setComponent(component);
        a.setTaskId(taskId);
        a.setAssignedById(securityUtils.getCurrentUserId());
        a.setAssignedAt(LocalDateTime.now());
        return a;
    }

    private Map<Long, ProjectTask> projectTasks(Scope scope) {
        return taskRepository.findByProjectIdAndOrganisationIdOrderByDisplayOrderAscIdAsc(scope.projectId(), scope.organisationId())
                .stream().collect(Collectors.toMap(ProjectTask::getId, Function.identity(), (a, b) -> a));
    }

    private Set<Long> projectTaskIds(Scope scope) {
        return projectTasks(scope).keySet();
    }

    /** Validates the browser-parsed tree and derives parent keys, depths and name paths. */
    List<ModelComponentBulkWriter.Row> validateTree(ComponentTreeRequest request) {
        if (request == null || request.keys() == null || request.names() == null || request.parents() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The component tree is incomplete.");
        }
        int n = request.keys().size();
        if (n == 0 || n > properties.getMaxComponents()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A model must have between 1 and " + properties.getMaxComponents() + " components.");
        }
        if (request.names().size() != n || request.parents().size() != n
                || (request.geometry() != null && request.geometry().size() != n)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The component tree columns differ in length.");
        }
        Set<String> seen = new HashSet<>(n * 2);
        String[] paths = new String[n];
        int[] depths = new int[n];
        // name -> occurrences so far, per parent index (+1 so that roots use slot 0)
        Map<Integer, Map<String, Integer>> siblingNames = new HashMap<>();
        List<ModelComponentBulkWriter.Row> rows = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            String key = request.keys().get(i);
            if (key == null || !COMPONENT_KEY.matcher(key).matches() || !seen.add(key)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or duplicate component key at index " + i + ".");
            }
            Integer parent = request.parents().get(i);
            if (parent == null || parent < -1 || parent >= i) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid parent index at component " + i + ".");
            }
            String name = truncate(clean(request.names().get(i)), 300);
            if (name.isEmpty()) name = "Component";
            int ordinal = siblingNames.computeIfAbsent(parent + 1, k -> new HashMap<>()).merge(name, 1, Integer::sum);
            String segment = name.replace("/", "\u2215") + "#" + ordinal;
            paths[i] = truncate(parent < 0 ? segment : paths[parent] + "/" + segment, 4000);
            depths[i] = parent < 0 ? 0 : depths[parent] + 1;
            boolean geometry = request.geometry() != null && Boolean.TRUE.equals(request.geometry().get(i));
            rows.add(new ModelComponentBulkWriter.Row(key, parent < 0 ? null : request.keys().get(parent), name,
                    paths[i], depths[i], i, geometry));
        }
        return rows;
    }

    static String sanitizeFileName(String fileName) {
        String name = Optional.ofNullable(fileName).orElse("model").replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        name = name.replaceAll("[^a-zA-Z0-9._ ()-]", "_").trim();
        if (name.isEmpty() || name.startsWith(".")) name = "model" + name;
        return truncate(name, 200);
    }

    private static String clean(String value) {
        return value == null ? "" : CONTROL_CHARS.matcher(value).replaceAll(" ").trim();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private ModelDto toDto(Project3DModel m) {
        return new ModelDto(m.getId(), m.getProjectId(), m.getVersionNumber(), m.getStatus().name(), m.isActive(),
                m.getOriginalFileName(), m.getFileFormat().name(), m.getFileSize(), m.getSha256(), m.getComponentCount(),
                m.getLengthUnit(), m.getUploadedByName(), m.getUploadedAt(), m.getProcessedAt());
    }

    private AssignmentDto toDto(TaskComponentAssignment a, ProjectTask task) {
        ModelComponent c = a.getComponent();
        return new AssignmentDto(a.getId(), c.getComponentKey(), c.getName(), c.isHasGeometry(), task.getId(),
                task.getName(), task.getWbsCode(), task.getPlannedStart(), task.getPlannedEnd());
    }
}
