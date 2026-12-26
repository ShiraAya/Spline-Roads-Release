package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.ForceBuild;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.sora.splineroads.editor.BoomGate;
import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.editor.EditorNetwork;
import com.sora.splineroads.editor.FacilitySurface;
import com.sora.splineroads.editor.FreeRampCodec;
import com.sora.splineroads.editor.FreeRampPlanner;
import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.InterchangeOptions;
import com.sora.splineroads.editor.NewRampPolicy;
import com.sora.splineroads.editor.NodeBatchReview;
import com.sora.splineroads.editor.NodeEditDraft;
import com.sora.splineroads.editor.PreviewTransfer;
import com.sora.splineroads.editor.RoadAccess;
import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.editor.StreetDecor;
import com.sora.splineroads.editor.StreetDecorStore;
import com.sora.splineroads.editor.SurfaceDecorations;
import com.sora.splineroads.editor.TemplateDrag;
import com.sora.splineroads.editor.models.FacilityCatalog;
import com.sora.splineroads.editor.models.FacilityModel;
import com.sora.splineroads.graph.BoundaryMesh;
import com.sora.splineroads.graph.BridgeDesign;
import com.sora.splineroads.graph.CircularRoute;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.DiamondLayout;
import com.sora.splineroads.graph.DrawnAccess;
import com.sora.splineroads.graph.DrawnAccessDraft;
import com.sora.splineroads.graph.ElevationMode;
import com.sora.splineroads.graph.FacilityTransform;
import com.sora.splineroads.graph.FreeRampDraft;
import com.sora.splineroads.graph.FreeRampGeometry;
import com.sora.splineroads.graph.Gantries;
import com.sora.splineroads.graph.GuideSigns;
import com.sora.splineroads.graph.InlineStation;
import com.sora.splineroads.graph.InterchangeLayout;
import com.sora.splineroads.graph.LaneJunctions;
import com.sora.splineroads.graph.LaneTapers;
import com.sora.splineroads.graph.ParallelRoadGeometry;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RailBeds;
import com.sora.splineroads.graph.RailFittings;
import com.sora.splineroads.graph.RampMouths;
import com.sora.splineroads.graph.RampOptions;
import com.sora.splineroads.graph.RampWaypoint;
import com.sora.splineroads.graph.RoadCurve;
import com.sora.splineroads.graph.RoadCut;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadForm;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadPaint;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.RoadSnapping;
import com.sora.splineroads.graph.Roundabouts;
import com.sora.splineroads.graph.SlipTurns;
import com.sora.splineroads.graph.StandardSections;
import com.sora.splineroads.graph.StreetLights;
import com.sora.splineroads.graph.TaperMode;
import com.sora.splineroads.graph.TerminalKind;
import com.sora.splineroads.graph.TerminalSpec;
import com.sora.splineroads.graph.ThroughRoute;
import com.sora.splineroads.graph.TollStation;
import com.sora.splineroads.graph.TrafficDirections;
import com.sora.splineroads.graph.TrafficSignals;
import com.sora.splineroads.rail.RailSelection;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera.NearPlane;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.ClipContext.Block;
import net.minecraft.world.level.ClipContext.Fluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult.Type;
import net.neoforged.neoforge.client.event.ViewportEvent.ComputeCameraAngles;
import org.joml.Quaterniond;
import org.joml.Vector3d;

final class EditorScreen extends Screen {
   private final Minecraft mc;
   private final EditorScreen.FreeRampEditor freeRamp = new EditorScreen.FreeRampEditor();
   private final Entity previous;
   private final CameraType oldView;
   private final boolean oldHud;
   private final Marker camera;
   private final EditorBodyGuard.Lease bodyLease;
   private Vec3 orbitAnchor;
   private boolean rising;
   private boolean leftShift;
   private boolean rightShift;
   private boolean wasActive;
   private Vec3 pivot;
   private float yaw;
   private float pitch = 90.0F;
   private double zoom = 38.0;
   private static final double[] CAMERA_SPEEDS = new double[]{0.25, 0.5, 1.0, 2.0, 4.0, 8.0, 16.0};
   private static int cameraSpeed = 2;
   private int noticeLeft = 12;
   private int noticeTop = 454;
   private int noticeRight;
   private long renderedScreenFrames;
   private boolean curved;
   private boolean circular;
   private boolean rotating;
   private boolean waiting;
   private UUID historyJob;
   private long historyRequest = -1L;
   private long historyPollAfter;
   private boolean historyUndo;
   private boolean viewportRightHeld;
   private boolean viewportRightDragged;
   private boolean viewportMiddleHeld;
   private double viewportPressX;
   private double viewportPressY;
   private Point3 start;
   private Point3 bend;
   private Point3 end;
   private Point3 hover;
   private final List<Point3> throughPoints = new ArrayList<>();
   private RoadSnapping.Hit lastThroughSnap;
   private boolean freeDrawing;
   private double throughX;
   private double throughY;
   private long throughClick;
   private Point3 conflictAt;
   private UUID inspection;
   private boolean inspectionClear;
   private final List<Point3> issues = new ArrayList<>();
   private final List<String> reasons = new ArrayList<>();
   private int issueIndex;
   private UUID startId;
   private UUID token;
   private UUID draftId = UUID.randomUUID();
   private String clearance = "5";
   private String status = "点击地面放置起点";
   private EditBox clearanceBox;
   private CrossSection profile = CrossSection.TWO_LANE.withLighting(StreetLights.Config.DEFAULT);
   private CrossSection drawingProfile;
   private boolean showHistory;
   private boolean showClearance;
   private boolean libraryClosed;
   private boolean propertiesClosed;
   private boolean snapPanel;
   private boolean oneSideContact;
   private final EnumSet<RoadSnapping.Mode> snaps = EnumSet.of(RoadSnapping.Mode.NODE, RoadSnapping.Mode.EDGE, RoadSnapping.Mode.TANGENT);
   private RoadSnapping.Hit snapStart;
   private RoadSnapping.Hit snapEnd;
   private RoadSnapping.Hit snapHover;
   private double gridStep = 1.0;
   private double angleStep = 15.0;
   private boolean heightSnap;
   private boolean pickingHeight;
   private boolean pickingParallel;
   private boolean parallelPlacement;
   private boolean parallelDragging;
   private boolean drawingJobPreview;
   private UUID drawingPreviewId;
   private String snapHeightInput = "";
   private String parallelDistanceInput = "";
   private Double parallelDistance;
   private UUID parallelRoad;
   private List<RoadGraph.Segment> parallelReference = List.of();
   private final Map<UUID, Long> parallelVersions = new LinkedHashMap<>();
   private int parallelSide = 1;
   private double parallelY;
   private List<RoadCurve> parallelCurves = List.of();
   private double computedParallelDistance = Double.NaN;
   private int computedParallelSide;
   private List<RoadGraph.Segment> computedParallelReference = List.of();
   private List<RoadCurve> parallelSources = List.of();
   private ParallelRoadGeometry.Range parallelRange;
   private boolean helpPanel;
   private int helpPage;
   private boolean suppressHover;
   private int lastMouseX;
   private int lastMouseY;
   private String mode = "绘制";
   private boolean lampAssist;
   private boolean secondPage;
   private boolean hints = true;
   private boolean rampTool;
   private boolean placeTemplate;
   private boolean mirrored;
   private final LaneConnectionPanel laneConnections = new LaneConnectionPanel(this);
   private boolean junctionChild;
   private UUID parentJunction;
   private final Map<UUID, Long> parentRoads = new LinkedHashMap<>();
   private int arms = 4;
   private int templateAngle;
   private int swapArm;
   private int turnIndex;
   private final int[] portMap = new int[]{0, 1, 2, 3, 4, 5};
   private boolean trumpetToll;
   private int loopMask = 5;
   private InterchangeLayout.Style interchangeStyle = InterchangeLayout.Style.SPUI;
   private String diamondRange = "600";
   private final Map<InterchangeLayout.Style, InterchangeLayout.MainRoadOptions> templateRoadOptions = new EnumMap<>(InterchangeLayout.Style.class);
   private String templateRoad = "main_1";
   private boolean templateRoadPanel;
   private Point3 templateCenter;
   private Point3 templateDragAnchor;
   Vec3 templateShift = Vec3.ZERO;
   private boolean inspectionRequested;
   private CrossSection basicProfile = CrossSection.TWO_LANE.withLighting(StreetLights.Config.DEFAULT);
   final List<CityEditor.Surface> interchangePreview = new ArrayList<>();
   SpatialRoads interchangePreviewIndex;
   final Map<UUID, List<RoadJunctions.Hub>> interchangePreviewHubs = new HashMap<>();
   private static final ThreadPoolExecutor TEMPLATE_PREVIEWS = newTemplatePreviewExecutor();
   private FutureTask<Void> templatePreviewTask;
   private long templatePreviewGeneration;
   private volatile String templatePreviewWorker = "";
   private List<Point3> planPorts = List.of();
   private List<Point3> planArmEnds = List.of();
   private List<String> pairLabels = List.of();
   final SurfaceBlockTool blockTool = new SurfaceBlockTool();
   private StreetDecor.Kind decorKind = StreetDecor.Kind.BUS_SHELTER;
   private int decorRotation;
   private int modelPage;
   private String modelId = "";
   private boolean facilitySnap = true;
   private boolean decorLifting;
   private Double decorHeight;
   private long decorHoverTick = Long.MIN_VALUE;
   private boolean removingDecor;
   private StreetDecor decorPreview;
   final StreetDecorSelection selectedDecor = new StreetDecorSelection(this);
   private boolean adjustEndpoints;
   private boolean allowLowering;
   private boolean styleList;
   private double relativeHeight;
   private Double fixedY;
   private boolean levelFromFirst;
   private boolean levelLocked;
   private boolean cardinalStraight;
   private String heightInput;
   private RoadGraph.Structure structure = RoadGraph.Structure.AUTO;
   private int handle = -1;
   private boolean draftHandleMoved;
   private boolean railMode;
   private String libraryGroup = "普通";
   private UUID focusedJunction;
   private UUID lastJunctionClick;
   private long junctionClickTime;
   private double junctionClickX;
   private double junctionClickY;
   private BlockPos railStart;
   private BlockPos railEnd;
   private String railClearance = "6";
   private String bedWidth = "0";
   private String poleSpacing = "24";
   private String wireHeight = "6.5";
   private boolean leftFence = true;
   private boolean rightFence = true;
   private boolean wire;
   private boolean poleLeft;
   private boolean meshFence;
   private boolean railDetails;
   private final List<RailSelection.Pair> railPairs = new ArrayList<>();
   List<RoadFixtures.Part> railPreviewParts = List.of();
   final List<CityEditor.Surface> extraRailPreviews = new ArrayList<>();
   final Map<UUID, CityEditor.Surface> staged = new HashMap<>();
   final Map<UUID, List<RoadFixtures.Part>> stagedFixtures = new HashMap<>();
   private int bandIndex;
   private int dragBand = -1;
   private int catalogPage;
   private int paletteDrag = -1;
   private int lastPalette = -1;
   private long paletteClick;
   private long dragStartTime;
   private double pressX;
   private double pressY;
   private double bandPointerX;
   private double bandPointerY;
   private double dropMarker = Double.NaN;
   private boolean bandDragging;
   private String catalog = "";
   private String presetName = "自定义横截面";
   private RoadPresetPanel roadPresets;
   private RoadLibrary roadCatalog;
   private List<RoadLibrary.Entry> choices = List.of();
   private String catalogQuery = "";
   private RoadLibrary.Filter catalogFilter = RoadLibrary.Filter.ALL;
   private Set<String> favoriteProfiles = Set.of();
   private EditBox searchField;
   private boolean naming;
   private EditBox nameBox;
   private EditBox widthBox;
   private EditBox materialBox;
   private EditBox liftBox;
   private final Map<UUID, Long> selection = new LinkedHashMap<>();
   private final Map<UUID, Long> clipboard = new LinkedHashMap<>();
   private boolean accessPreview;
   private DrawnAccessDraft.Match accessDraft;
   private CrossSection.Flow accessGroundFlow = CrossSection.Flow.NONE;
   private UUID batchToken;
   private UUID dragNode;
   private final NodeEditDraft nodeEdits = new NodeEditDraft();
   private final NodeBatchReview nodeReview = new NodeBatchReview();
   private Point3 dragPosition;
   private Point3 dragOrigin;
   private UUID handleRoad;
   private boolean outgoingHandle;
   private double boxX;
   private double boxY;
   private double boxEndX;
   private double boxEndY;
   private boolean boxing;
   private boolean layerPanel;
   private boolean layerLocked;
   private boolean hideOtherLayers;
   private boolean movingObjects;
   private String moveOffset = "0 0 0";
   boolean xray;
   private double layerMin;
   private double layerMax;
   private String lowerText;
   private String upperText;
   private List<UUID> previousHits = List.of();
   private int hitIndex;
   private double hitX;
   private double hitY;
   private long selectionEpoch = -1L;
   private Set<UUID> selectionKeys = Set.of();
   private Set<UUID> selectedCurve = Set.of();
   private String roadNameInput = "";
   private String limitInput = "";
   private String elevationInput = "";
   private boolean speedPanel;
   private boolean requestedWire;
   private BoomGate.Travel gateTravel = BoomGate.Travel.BOTH;
   private BoomGate.Mode gateMode = BoomGate.Mode.MANUAL;
   private String propertyMessage = "";
   private boolean precise;
   private EditBox exactStart;
   private EditBox exactEnd;
   private EditBox exactBend;
   private final BoundaryPanel boundaryPanel = new BoundaryPanel(this);
   final MetroPanel metroPanel = new MetroPanel(this);
   final MetroScene metroScene = new MetroScene(this);
   final ZonePanel zonePanel = new ZonePanel(this);
   final ParkingPanel parkingPanel = new ParkingPanel(this);
   private final PlantingPanel plantingPanel = new PlantingPanel(this);
   private final LaneMarkingPanel markingPanel = new LaneMarkingPanel(this);
   private final TollPanel tollPanel = new TollPanel(this);
   private final TollPanel inlinePanel = new TollPanel(this);
   private final SignalPanel signalPanel = new SignalPanel(this);
   final FixturePanel fixturePanel = new FixturePanel(this);
   private final GantryPanel gantryPanel = new GantryPanel(this);
   private final TaperPanel taperPanel = new TaperPanel(this);
   private CompoundTag taperRequest;
   private CompoundTag gantryEdit;
   private final JobPanel jobPanel = new JobPanel(this);
   BoundaryMesh.Policy leftBoundary = BoundaryMesh.Policy.AUTO;
   BoundaryMesh.Policy rightBoundary = BoundaryMesh.Policy.AUTO;
   boolean editLeft;
   boolean terrainWork = true;
   private CompoundTag boundaryEdit;
   private CompoundTag turnEdit;
   private CompoundTag terrainPreview;
   private ListTag crossingPreview = new ListTag();
   private ListTag socketPreview = new ListTag();
   final Map<UUID, CityEditor.Surface> lanePreviewRoads = new LinkedHashMap<>();
   final Set<UUID> removalPreview = new HashSet<>();
   List<EditorScreen.TollDraft> tollDraft = List.of();
   SpatialRoads lanePreviewIndex;
   private boolean terrainDialog;
   private boolean awaitingDraftReview;
   private UUID queuedDraft;
   private UUID templateNode;
   private boolean slipLeft;
   private List<SlipTurns.Choice> slipChoices = List.of();
   private SlipTurns.Choice slipChoice;
   private final PreviewTransfer previewTransfer = new PreviewTransfer();
   private boolean reviewingSlip;
   private boolean slipError;
   private boolean restoringSlip;
   private Point3 ringCenter;
   private String ringRadius = "20";
   private int ringLanes = 1;
   private boolean ringLeft;
   private boolean ringRail;
   private boolean ringPlanted;
   private UUID editRing;
   private final RingImpactList ringImpact = new RingImpactList();
   private static final int H = 506;
   private static final AtomicLong REQUEST_SEQUENCE = new AtomicLong();
   private long request = REQUEST_SEQUENCE.incrementAndGet();
   RoadRibbon draft;
   private RoadRibbon lastPaintedDraft;
   private CrossSection lastPaintedProfile;
   private List<RoadPaint.Strip> cachedPaint = List.of();
   private int rightPanelBottom;
   private int selectionPanelBottom;
   private int libraryBottom;
   private boolean railEmbankment;
   private RailFittings.Fence requestedFence = RailFittings.Fence.CONCRETE;
   private RoadGraph.Structure railStructure = RoadGraph.Structure.AUTO;
   private static final StandardSections.Component[] components = StandardSections.Component.values();
   private int addComponent;
   private boolean furniturePage;
   private EditBox plantSpacingBox;
   private EditBox lampSpacingBox;
   private static final List<String> WALK_FINISHES = List.of(
      "stone_bricks", "bricks", "polished_andesite", "polished_diorite", "polished_granite", "smooth_stone"
   );
   private static final List<String> WALK_FINISH_NAMES = List.of("石砖", "红砖", "磨制安山岩", "磨制闪长岩", "磨制花岗岩", "平滑石头");
   private boolean structureMenu;
   private boolean bridgePanel;
   private boolean editingBridge;
   private boolean tunnelPanel;
   private boolean tunnelWall;
   private BridgeDesign.Type bridgeType;
   private BridgeDesign.Extension bridgeExtension;
   private String bridgeSpan;
   private String bridgeRise;
   private String bridgeGrade;
   private String bridgeDepth;
   private RoadGraph.Structure tunnelType;
   private int viewTicks;
   private long sentCenter = Long.MIN_VALUE;
   private int sentRadius;
   private int sentEffectiveRadius;
   private UUID viewRequest;
   private boolean awaitingCameraChunks;
   private boolean parkingMouth;
   private long hoverTick = Long.MIN_VALUE;
   private final Map<CityEditor.Surface, EditorScreen.SlopeWarning> slopeWarnings = new IdentityHashMap<>();
   private RoadRibbon slopeDraft;
   private CrossSection slopeProfile;
   private EditorScreen.SlopeWarning draftSlopeWarning;

   private void cameraSpeed(int step) {
      cameraSpeed = Mth.clamp(cameraSpeed + step, 0, CAMERA_SPEEDS.length - 1);
      this.init();
   }

   private boolean drawingHud() {
      return !this.designScreen() && Set.of("绘制", "框选", "节点").contains(this.mode);
   }

   float viewingDistance() {
      return (float)this.zoom;
   }

   FreeRampSession freeRampSession() {
      return this.freeRamp.state;
   }

   long freeRampValidationRequest() {
      return this.freeRamp.previewRequest;
   }

   Point3 freeRampWaypoint(int index) {
      return this.freeRamp.waypointPoint(index);
   }

   void noteRoadPreviewRendered(int roads) {
      if (this.freeRamp.active() && this.lanePreviewIndex != null && roads != 0) {
         if (this.freeRamp.renderedPreviewRequest != this.request) {
            this.freeRamp.renderedPreviewFrames = 0;
         }

         this.freeRamp.renderedPreviewRequest = this.request;
         this.freeRamp.renderedPreviewFrames++;
         if (this.freeRamp.previewRequest == this.request
            && this.freeRamp.previewGeneration == this.freeRamp.generation
            && this.freeRamp.previewReceivedAt > 0L
            && this.freeRamp.renderedPreviewFrames >= 2
            && this.freeRamp.previewDrawnAt == 0L) {
            this.freeRamp.previewDrawnAt = Util.getMillis();
         }
      }
   }

   boolean roadPreviewVisible() {
      return this.freeRamp.active()
         && this.freeRamp.renderedPreviewRequest == this.request
         && this.freeRamp.renderedPreviewFrames >= 2
         && this.freeRamp.solvedGeneration == this.freeRamp.generation;
   }

   EditorScreen.PreviewTiming freeRampPreviewTiming() {
      return this.freeRamp.previewRequest == this.request && this.freeRamp.previewGeneration == this.freeRamp.generation && this.freeRamp.previewDrawnAt > 0L
         ? new EditorScreen.PreviewTiming(
            this.request,
            this.freeRamp.generation,
            this.freeRamp.previewSentAt,
            this.freeRamp.previewReceivedAt,
            this.freeRamp.previewDrawnAt,
            this.freeRamp.previewPolls
         )
         : null;
   }

   long renderedScreenFrames() {
      return this.renderedScreenFrames;
   }

   Point3 conflictMarker() {
      return this.conflictAt;
   }

   private void resetPairs() {
      int i = 0;

      while (i < this.portMap.length) {
         this.portMap[i] = i++;
      }

      this.swapArm = 0;
   }

   private boolean existingDiamond() {
      return !this.placeTemplate && this.interchangeStyle == InterchangeLayout.Style.SPUI;
   }

   private boolean selectedSlowRoad() {
      return !this.placeTemplate
         && this.selection
            .keySet()
            .stream()
            .map(CityEditor::surface)
            .filter(Objects::nonNull)
            .anyMatch(s -> NewRampPolicy.restricted(s.segment().edge().profile()));
   }

   private List<InterchangeLayout.Style> interchangeChoices() {
      boolean slow = this.selectedSlowRoad();
      return InterchangeLayout.Style.choices(this.arms)
         .stream()
         .filter(style -> this.placeTemplate || style != InterchangeLayout.Style.DIAMOND)
         .filter(style -> !slow || style.supportsSlowRoads(false))
         .toList();
   }

   private String interchangeLabel(InterchangeLayout.Style style) {
      return !this.placeTemplate && style == InterchangeLayout.Style.SPUI ? "菱形" : style.label;
   }

   private String interchangeSelectionHint() {
      return this.existingDiamond() ? "选择上层高架和下层道路 · 自动识别上下层，沿用或生成下层路口" : "先选主路 A，再选主路 B";
   }

   private InterchangeLayout.MainRoadOptions templateOptions() {
      return DiamondLayout.normalize(
         this.interchangeStyle, this.templateRoadOptions.computeIfAbsent(this.interchangeStyle, InterchangeLayout.MainRoadOptions::defaults)
      );
   }

   private InterchangeLayout.MainRoad selectedTemplateRoad() {
      List<InterchangeLayout.MainRoad> roads = InterchangeLayout.mainRoads(this.interchangeStyle);
      InterchangeLayout.MainRoad selected = roads.stream().filter(road -> road.id().equals(this.templateRoad)).findFirst().orElse(roads.get(0));
      this.templateRoad = selected.id();
      return selected;
   }

   private void updateTemplateRoad(InterchangeLayout.Options options) {
      this.templateRoadOptions
         .put(this.interchangeStyle, DiamondLayout.normalize(this.interchangeStyle, this.templateOptions().with(this.selectedTemplateRoad().id(), options)));
      this.designPreview();
   }

   static ThreadPoolExecutor newTemplatePreviewExecutor() {
      ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), task -> {
         Thread worker = new Thread(task, "SplineRoads-template-preview");
         worker.setDaemon(true);
         return worker;
      }, (task, pool) -> {
         if (pool.isShutdown()) {
            throw new RejectedExecutionException("Template preview worker is closed");
         } else {
            Runnable superseded = pool.getQueue().poll();
            if (superseded instanceof Future<?> future) {
               future.cancel(true);
            }

            pool.execute(task);
         }
      });
      executor.allowCoreThreadTimeOut(true);
      return executor;
   }

   String templatePreviewWorker() {
      return this.templatePreviewWorker;
   }

   private void cancelTemplatePreview() {
      this.templatePreviewGeneration++;
      if (this.templatePreviewTask != null) {
         this.templatePreviewTask.cancel(true);
         TEMPLATE_PREVIEWS.remove(this.templatePreviewTask);
         this.templatePreviewTask = null;
      }
   }

   private static void checkTemplatePreviewCancellation() {
      if (Thread.currentThread().isInterrupted()) {
         throw new CancellationException("立交预览已取消");
      }
   }

   private static EditorScreen.TemplatePreview buildTemplatePreview(
      CompoundTag input, List<RoadGraph.Segment> fitted, UUID owner, InterchangeLayout.Style style, boolean mirror, int loops, boolean toll
   ) {
      checkTemplatePreviewCancellation();
      List<RoadGraph.Segment> roads;
      List<Point3> ports;
      if (input.contains("FittedPorts")) {
         roads = fitted;
         ports = input.getList("FittedPorts", 10).stream().map(v -> GraphStorage.point((CompoundTag)v)).toList();
      } else {
         InterchangeLayout.Plan plan = InterchangeLayout.place(
            style,
            owner,
            GraphStorage.point(input.getCompound("DesignCenter")),
            input.getDouble("DesignAngle"),
            mirror,
            loops,
            false,
            InterchangeOptions.readRoads(input, style)
         );
         checkTemplatePreviewCancellation();
         plan = InterchangeLayout.trumpetToll(plan, toll);
         ArrayList<RoadGraph.Segment> generated = new ArrayList<>(plan.roads());

         for (Tag entry : input.getList("Approaches", 10)) {
            generated.add(GraphStorage.readSegment((CompoundTag)entry));
         }

         roads = List.copyOf(generated);
         ports = plan.ports().stream().map(RoadGraph.Node::position).toList();
      }

      checkTemplatePreviewCancellation();
      SpatialRoads index = new SpatialRoads();

      try {
         index.installTemplatePreview(roads);
         checkTemplatePreviewCancellation();
         HashMap<UUID, List<RoadJunctions.Hub>> hubs = new HashMap<>();

         for (RoadJunctions.Hub hub : index.hubs()) {
            UUID id = hub.cuts().keySet().stream().min(UUID::compareTo).orElseThrow();
            hubs.computeIfAbsent(id, key -> new ArrayList<>()).add(hub);
         }

         hubs.replaceAll((id, values) -> List.copyOf(values));
         ArrayList<CityEditor.Surface> surfaces = new ArrayList<>();

         for (RoadGraph.Segment road : roads) {
            checkTemplatePreviewCancellation();
            CityEditor.Surface surface = new CityEditor.Surface(road, road.ribbon(), 0L);
            surface.interchangeGeometry(index);
            surfaces.add(surface);
         }

         checkTemplatePreviewCancellation();
         ArrayList<Point3> ends = new ArrayList<>();
         ArrayList<String> labels = new ArrayList<>();

         for (Tag entry : input.getList("InterchangePairs", 10)) {
            CompoundTag row = (CompoundTag)entry;
            ends.add(GraphStorage.point(row.getCompound("ArmEnd")));
            labels.add(row.contains("Label") ? row.getString("Label") : "臂" + ends.size() + " → 口" + row.getInt("Port"));
         }

         return new EditorScreen.TemplatePreview(List.copyOf(surfaces), index, Map.copyOf(hubs), List.copyOf(ports), List.copyOf(ends), List.copyOf(labels));
      } catch (RuntimeException var17) {
         index.close();
         throw var17;
      }
   }

   private void cacheInterchangePreview(CompoundTag reply) {
      this.cancelTemplatePreview();
      long generation = this.templatePreviewGeneration;
      long expectedRequest = this.request;
      CompoundTag input = reply.copy();
      List<RoadGraph.Segment> fitted = this.interchangePreview.stream().map(CityEditor.Surface::segment).toList();
      InterchangeLayout.Style style = input.contains("TemplateStyle")
         ? InterchangeLayout.Style.valueOf(input.getString("TemplateStyle"))
         : this.interchangeStyle;
      boolean mirror = input.contains("TemplateMirror") ? input.getBoolean("TemplateMirror") : this.mirrored;
      int loops = input.contains("TemplateLoops") ? input.getInt("TemplateLoops") : this.loopMask;
      boolean toll = input.contains("TemplateToll") ? input.getBoolean("TemplateToll") : this.trumpetToll && style == InterchangeLayout.Style.DOUBLE_TRUMPET;
      UUID owner = this.mc.player.getUUID();
      this.status = "正在生成立交预览";
      this.templatePreviewWorker = "";
      this.templatePreviewTask = new FutureTask<>(() -> {
         this.templatePreviewWorker = Thread.currentThread().getName();

         try {
            EditorScreen.TemplatePreview result = buildTemplatePreview(input, fitted, owner, style, mirror, loops, toll);
            this.mc.execute(() -> {
               if (this.mc.screen == this && this.request == expectedRequest && this.templatePreviewGeneration == generation) {
                  this.templatePreviewTask = null;
                  this.interchangePreview.forEach(CityEditor::release);
                  if (this.interchangePreviewIndex != null) {
                     this.interchangePreviewIndex.close();
                  }

                  this.interchangePreview.clear();
                  this.interchangePreview.addAll(result.roads());
                  this.interchangePreviewIndex = result.index();
                  this.interchangePreviewHubs.clear();
                  this.interchangePreviewHubs.putAll(result.hubs());
                  this.planPorts = result.ports();
                  this.planArmEnds = result.ends();
                  this.pairLabels = result.labels();
                  if (!this.status.equals("正在生成立交预览")) {
                     input.putString("Text", this.status);
                  }

                  input.remove("DesignCenter");
                  input.remove("Inspection");
                  input.remove("RingImpact");
                  this.receive(input);
               } else {
                  result.index().close();
               }
            });
         } catch (RuntimeException var13) {
            this.mc.execute(() -> {
               if (this.mc.screen == this && this.request == expectedRequest && this.templatePreviewGeneration == generation) {
                  this.templatePreviewTask = null;
                  this.waiting = false;
                  this.inspectionRequested = false;
                  this.status = "立交预览失败：" + var13.getMessage();
                  this.init();
               }
            });
         }

         return null;
      });
      TEMPLATE_PREVIEWS.execute(this.templatePreviewTask);
      this.init();
   }

   boolean blockMode() {
      return this.mode.equals("贴面装饰");
   }

   private boolean modelMenu() {
      return this.mode.equals("自定义设施");
   }

   private StreetDecor placementPreview(Point3 at) {
      return this.decorKind == StreetDecor.Kind.CUSTOM
         ? StreetDecor.custom(null, null, at, this.decorRotation, this.modelId)
         : StreetDecor.preview(this.decorKind, at, this.decorRotation);
   }

   StreetDecor customGhost() {
      StreetDecor ghost = this.editingDecor() && this.selectedDecor.hiddenSourceId() != null
         ? this.selectedDecor.shown()
         : (this.decorMode() && !this.removingDecor ? this.decorPreview : null);
      return ghost != null && ghost.kind == StreetDecor.Kind.CUSTOM ? ghost : null;
   }

   private boolean decorMode() {
      return this.mode.equals("其他设施");
   }

   private boolean editingDecor() {
      return this.mode.equals("框选") && this.selectedDecor.active();
   }

   List<RoadFixtures.Part> decorGhost() {
      if (this.editingDecor()) {
         return this.selectedDecor.shown().parts();
      } else {
         return this.decorMode() && this.decorPreview != null && !this.removingDecor ? this.decorPreview.parts() : List.of();
      }
   }

   GantryPanel.Preview gantryPreview() {
      return this.mode.equals("龙门架") ? this.gantryPanel.preview() : null;
   }

   void sendDecorEdit(CompoundTag msg) {
      msg.putLong("Request", this.nextRequest());
      this.selectedDecor.submitted(this.request);
      this.waiting = true;
      EditorNetwork.send(msg);
      this.init();
   }

   boolean facilitySnap() {
      return this.facilitySnap;
   }

   void toggleFacilitySnap() {
      this.facilitySnap = !this.facilitySnap;
      this.decorHeight = this.decorPreview == null ? null : this.decorPreview.foot.y();
   }

   String facilitySnapLabel() {
      return "吸附表面 · " + (this.facilitySnap ? "开" : "关");
   }

   String facilityMoveHint() {
      return "Ctrl+滚轮旋转 · " + (this.facilitySnap ? "拖动自动贴合表面" : "Ctrl+拖动升降");
   }

   private boolean facilityRotationActive() {
      return this.decorMode() && !this.removingDecor || this.editingDecor() || this.editingFixture() || this.mode.equals("龙门架");
   }

   Point3 snapFacility(Point3 foot, double x, double y) {
      double ceiling = foot.y();
      if (Double.isFinite(x) && Double.isFinite(y)) {
         Vec3 target = this.facilityPointing(x, y);
         if (target != null) {
            ceiling = Math.max(ceiling, target.y);
         }
      }

      Point3 point = FacilitySurface.snap(this.mc.level, foot, ceiling);
      return point == null ? foot : point;
   }

   private Vec3 facilityPointing(double x, double y) {
      Camera view = this.mc.gameRenderer.getMainCamera();
      Vec3 eye = view.getPosition();
      Vec3 ray = view.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
      return FacilitySurface.pointing(this.mc.level, eye, ray, 510.0, this.camera);
   }

   private boolean designScreen() {
      return this.mode.equals("路口") || this.mode.equals("自动立交") || this.mode.equals("设施") || this.decorMode() || this.modelMenu() || this.blockMode();
   }

   boolean eligible(UUID id) {
      CityEditor.Surface s = CityEditor.surface(id);
      return s != null && (!this.layerLocked || s.maxRoadY >= this.layerMin - 1.0E-7 && s.minRoadY <= this.layerMax + 1.0E-7);
   }

   boolean replacedByInterchange(UUID id) {
      return !this.interchangePreview.isEmpty() && this.ringImpact.contains(id);
   }

   boolean replacedByRoadPreview(UUID id) {
      return (this.freeRamp.active() || this.drawingJobPreview || this.mode.equals("路内收费站")) && this.removalPreview.contains(id);
   }

   boolean hideLayer(UUID id) {
      return this.hideOtherLayers && !this.eligible(id);
   }

   boolean batchStaticRoads() {
      return this.selection.isEmpty()
         && !this.hideOtherLayers
         && this.staged.isEmpty()
         && this.stagedFixtures.isEmpty()
         && this.lanePreviewRoads.isEmpty()
         && this.removalPreview.isEmpty()
         && this.interchangePreview.isEmpty();
   }

   boolean individualRoad(UUID id) {
      return this.selected(id)
         || this.staged.containsKey(id)
         || this.stagedFixtures.containsKey(id)
         || this.lanePreviewRoads.containsKey(id)
         || this.removalPreview.contains(id)
         || this.hideLayer(id)
         || this.replacedByInterchange(id);
   }

   boolean selected(UUID id) {
      if (this.selection.containsKey(id)) {
         return true;
      } else {
         long epoch = ContinuousCollision.renderEpoch(this.mc.level);
         if (this.selectionEpoch != epoch || !this.selectionKeys.equals(this.selection.keySet())) {
            this.selectionEpoch = epoch;
            this.selectionKeys = Set.copyOf(this.selection.keySet());
            this.selectedCurve = Set.copyOf(this.propertySelection(this.selection).keySet());
         }

         return this.selectedCurve.contains(id);
      }
   }

   private Map<UUID, Long> selectedRoadSections(Map<UUID, Long> selected) {
      LinkedHashMap<UUID, Long> result = new LinkedHashMap<>(selected);

      for (UUID id : selected.keySet()) {
         for (UUID piece : ContinuousCollision.authoredRoad(this.mc.level, id)) {
            CityEditor.Surface s = CityEditor.surface(piece);
            if (s != null) {
               result.putIfAbsent(piece, s.version());
            }
         }
      }

      return result;
   }

   private Map<UUID, Long> propertySelection(Map<UUID, Long> selected) {
      LinkedHashMap<UUID, Long> result = new LinkedHashMap<>();

      for (UUID id : selected.keySet()) {
         CityEditor.Surface surface = CityEditor.surface(id);
         if (surface != null && surface.segment().edge().interchange() != null) {
            RoadGraph.Edge edge = surface.segment().edge();
            result.put(id, selected.get(id));

            for (CityEditor.Surface peer : CityEditor.surfaces()) {
               RoadGraph.Edge e = peer.segment().edge();
               if (e.alignment().equals(edge.alignment()) && InterchangeLayout.same(e, edge)) {
                  result.putIfAbsent(e.id(), peer.version());
               }
            }
         } else {
            result.putAll(this.selectedRoadSections(Map.of(id, selected.get(id))));
         }
      }

      return result;
   }

   private Map<UUID, Long> wholeSelection(Map<UUID, Long> selected) {
      Map<UUID, Long> result = this.selectedRoadSections(selected);
      HashSet<UUID> groups = new HashSet<>();

      for (UUID id : selected.keySet()) {
         CityEditor.Surface surface = CityEditor.surface(id);
         if (surface != null && surface.segment().edge().interchange() != null) {
            groups.add(surface.segment().edge().interchange().group());
         }
      }

      if (!groups.isEmpty()) {
         for (CityEditor.Surface surface : CityEditor.surfaces()) {
            RoadGraph.Edge edge = surface.segment().edge();
            if (edge.interchange() != null && groups.contains(edge.interchange().group())) {
               result.put(edge.id(), surface.version());
            }
         }
      }

      return result;
   }

   private Map<UUID, Long> directionSelection() {
      LinkedHashMap<UUID, Long> result = new LinkedHashMap<>();

      for (Entry<UUID, Long> entry : this.selectedRoadSections(this.selection).entrySet()) {
         CityEditor.Surface surface = CityEditor.surface(entry.getKey());
         if (surface != null && TrafficDirections.oneWay(surface.segment()) != CrossSection.Flow.NONE) {
            result.put(entry.getKey(), entry.getValue());
         }
      }

      return result;
   }

   private boolean canReverseTraffic() {
      if (this.selection.isEmpty()) {
         return false;
      } else {
         for (UUID id : this.selection.keySet()) {
            CityEditor.Surface surface = CityEditor.surface(id);
            if (surface == null
               || surface.segment().edge().interchange() != null
               || surface.segment().edge().toll() != null
               || TrafficDirections.oneWay(surface.segment()) == CrossSection.Flow.NONE) {
               return false;
            }
         }

         return true;
      }
   }

   private List<RoadGraph.Edge> selectedEdges() {
      return this.propertySelection(this.selection)
         .keySet()
         .stream()
         .map(CityEditor::surface)
         .filter(Objects::nonNull)
         .map(surface -> surface.segment().edge())
         .toList();
   }

   private void openRoadProperties() {
      this.readRoadProperties();
      this.speedPanel = true;
      this.propertiesClosed = false;
      this.init();
   }

   private void readRoadProperties() {
      List<Integer> speeds = this.selectedEdges().stream().map(e -> e.profile().speedLimit()).distinct().toList();
      CityEditor.Surface road = this.inspected();
      this.roadNameInput = road == null ? "" : road.segment().edge().profile().roadName();
      this.elevationInput = road == null ? "" : Double.toString(road.segment().start().position().y());
      this.limitInput = speeds.size() == 1 ? Integer.toString(speeds.get(0)) : "";
   }

   private boolean containsRail() {
      return this.selection.keySet().stream().map(CityEditor::surface).filter(Objects::nonNull).anyMatch(s -> !s.segment().edge().rail().sources().isEmpty());
   }

   private boolean railOnly() {
      return !this.selection.isEmpty()
         && this.selection.keySet().stream().map(CityEditor::surface).allMatch(s -> s != null && !s.segment().edge().rail().sources().isEmpty());
   }

   private void railStructureControls(RoadGraph.Edge edge, int x, int y, int width) {
      RailFittings.Fence fence = edge.rail().fittings().fence();
      int half = (width - 7) / 2;
      this.control(x, y, half, 26, "混凝土护栏", fence == RailFittings.Fence.CONCRETE, () -> {
         this.requestedFence = RailFittings.Fence.CONCRETE;
         this.batch("railFence", null);
      });
      this.control(x + width - half, y, half, 26, "护栏网", fence == RailFittings.Fence.MESH, () -> {
         this.requestedFence = RailFittings.Fence.MESH;
         this.batch("railFence", null);
      });
      boolean raised = edge.profile().id().equals("rail_embankment");
      boolean ground = RailBeds.groundStyleAllowed(edge);
      this.control(x, y + 33, width, 26, !ground ? "地面路基可改样式" : (raised ? "改为标准地面路基" : "改为地面梯形路堤"), false, () -> this.batch("railStyle", null)).active = ground;
   }

   private void railPropertyControls() {
      int x = this.right() + 13;
      if (this.railOnly()) {
         boolean allOn = this.selectedEdges().stream().allMatch(e -> e.rail().fittings().catenary());
         boolean allOff = this.selectedEdges().stream().noneMatch(e -> e.rail().fittings().catenary());
         this.control(x, 143, 92, 26, "添加接触网", allOn, () -> {
            this.requestedWire = true;
            this.batch("railWire", null);
         }).active = !allOn && !this.waiting;
         this.control(x + 99, 143, 91, 26, "移除接触网", allOff, () -> {
            this.requestedWire = false;
            this.batch("railWire", null);
         }).active = !allOff && !this.waiting;
         if (this.selection.size() == 1) {
            this.railStructureControls(this.inspected().segment().edge(), x, 180, 190);
         }

         this.control(x, 256, 190, 26, "确认变更", true, this::submit).active = this.batchToken != null && !this.waiting;
      }

      this.control(x, this.railOnly() ? 292 : 158, 190, 25, "返回选区", false, () -> {
         this.invalidate();
         this.speedPanel = false;
         this.init();
      });
   }

   private void roadPropertyControls() {
      if (this.containsRail()) {
         this.railPropertyControls();
      } else {
         int x = this.right() + 13;
         EditBox field = this.field(x, 144, 190, this.limitInput, "路段限速");
         field.setMaxLength(3);
         field.setResponder(v -> {
            this.limitInput = v;
            this.invalidate();
         });
         this.control(x, 183, 190, 26, "预览路段限速", false, () -> {
            try {
               int limit = Integer.parseInt(this.limitInput);
               if (limit < 0 || limit > 999) {
                  throw new NumberFormatException();
               }

               this.batch("speedLimit", null);
            } catch (NumberFormatException var2x) {
               this.status = "请输入 0–999，0 表示未设置";
            }
         });
         boolean assembled = this.selectedEdges().stream().anyMatch(e -> e.interchange() != null);
         EditBox height = this.field(x, 245, 190, this.elevationInput, "整路绝对标高");
         height.setEditable(!assembled);
         height.setResponder(v -> {
            this.elevationInput = v;
            this.invalidate();
         });
         this.control(x, 273, 190, 26, "预览整路标高", false, () -> {
            try {
               if (!Double.isFinite(Double.parseDouble(this.elevationInput))) {
                  throw new NumberFormatException();
               }

               this.batch("elevation", null);
            } catch (NumberFormatException var2x) {
               this.status = "请输入有效的绝对 Y 坐标";
            }
         }).active = !assembled;
         this.control(x, 305, 190, 25, "为已有道路生成碰撞方块", false, () -> this.batch("bakeDeck", null));
         this.control(x, 336, 190, 26, "确认变更", true, this::submit).active = this.batchToken != null && !this.waiting;
         EditBox name = this.field(x, 372, 190, this.roadNameInput, "道路名称");
         name.setMaxLength(32);
         name.setHint(EditorStyle.styled("道路名称 / 主名 | 副名"));
         name.setResponder(v -> {
            this.roadNameInput = v;
            this.invalidate();
         });
         this.control(x, 403, 190, 25, "预览整路名称", false, () -> this.batch("roadName", null));
         this.control(x, 433, 190, 23, "返回选区", false, () -> {
            this.speedPanel = false;
            this.init();
         });
      }
   }

   private String decorUseHint(StreetDecor.Kind kind) {
      return kind == StreetDecor.Kind.BOOM_GATE && this.gateMode != BoomGate.Mode.MANUAL ? this.gateMode.label : kind.useHint();
   }

   boolean metro() {
      return this.mode.equals("地铁");
   }

   long submitMetro(CompoundTag msg, String message) {
      if (this.waiting) {
         return -1L;
      } else {
         this.clearMetroConflict();
         msg.putLong("Request", this.nextRequest());
         this.waiting = true;
         this.status = message;
         EditorNetwork.send(msg);
         this.init();
         return this.request;
      }
   }

   void clearMetroConflict() {
      this.conflictAt = null;
      this.metroScene.clear();
   }

   double metroScale() {
      return this.scale();
   }

   void focusMetro(Vec3 point) {
      if (point != null) {
         this.pivot = point;
         this.updateCamera();
      }
   }

   boolean zoning() {
      return this.mode.equals("划区");
   }

   void submitZone(CompoundTag msg, String message) {
      if (!this.waiting) {
         msg.putLong("Request", this.nextRequest());
         this.waiting = true;
         this.status = message;
         EditorNetwork.send(msg);
         this.init();
      }
   }

   boolean parking() {
      return this.mode.equals("停车场");
   }

   void submitParking(CompoundTag msg) {
      msg.putLong("Request", this.nextRequest());
      this.waiting = true;
      this.status = "正在校验停车场";
      EditorNetwork.send(msg);
      this.init();
   }

   void submitPlanting(CompoundTag msg) {
      if (!this.waiting) {
         msg.putLong("Request", this.nextRequest());
         this.waiting = true;
         this.status = "clearVegetation".equals(msg.getString("Action")) ? "正在按树种清除植被" : "正在植树";
         EditorNetwork.send(msg);
         this.init();
      }
   }

   boolean previewingMarkings() {
      return this.mode.equals("标线") && !this.staged.isEmpty();
   }

   void previewMarking(ListTag pieces, String key, RoadPaint.Pattern pattern) {
      this.invalidate();
      CompoundTag msg = EditorNetwork.message("batchPrepare");
      msg.putLong("Request", this.nextRequest());
      msg.putString("Op", "dividerPaint");
      msg.put("Selected", pieces);
      msg.putString("Divider", key);
      msg.putString("Pattern", pattern.name());
      this.waiting = true;
      this.status = "正在预览分界线";
      EditorNetwork.send(msg);
      this.init();
   }

   boolean singleRoad() {
      return this.selection.size() == 1 && this.inspected() != null;
   }

   void openTaper() {
      if (this.singleRoad()) {
         this.invalidate();
         this.mode = "框选";
         this.layerPanel = false;
         this.movingObjects = false;
         this.propertiesClosed = false;
         this.taperPanel.open();
         this.init();
      }
   }

   void clearTaperPreview() {
      this.invalidate();
      if (this.mode.equals("收费站") && this.start != null) {
         this.rebuild(this.end == null ? this.hover : this.end);
      }
   }

   void planTaper(CompoundTag input) {
      this.taperRequest = input;
      this.batch("taper", null);
   }

   boolean taperReady() {
      return this.batchToken != null && !this.waiting;
   }

   void confirmTaper() {
      if (this.taperReady() || this.facilityQueueReady()) {
         this.submit();
      }
   }

   boolean facilityQueueReady() {
      return this.mode.equals("路内收费站") && this.queuedDraft != null && !this.waiting;
   }

   void openJobs() {
      this.mode = "施工任务";
      this.jobPanel.open();
      this.init();
   }

   CompoundTag jobStatus() {
      return this.jobPanel.snapshot();
   }

   Point3 jobStart() {
      return this.start != null ? this.start : new Point3(this.pivot.x, this.pivot.y, this.pivot.z);
   }

   Point3 jobEnd() {
      return this.end == null ? this.jobStart() : this.end;
   }

   void locateJob(Point3 p) {
      this.pivot = new Vec3(p.x(), p.y(), p.z());
      this.updateCamera();
      this.returnToWorld();
   }

   void queueJob(Point3 a, Point3 b) {
      RoadCurve c = a.equals(this.start) && b.equals(this.end) ? this.curve(b) : RoadCurve.line(a, b);
      if (a.distance(b) < 1.0E-6) {
         throw new IllegalArgumentException("请设置不同的起点和终点");
      } else {
         CompoundTag t = EditorNetwork.message("job");
         t.putString("Op", "new");
         t.put("Start", GraphStorage.point(a));
         t.put("End", GraphStorage.point(b));
         t.put("Out", GraphStorage.point(c.out()));
         t.put("In", GraphStorage.point(c.in()));
         if (a.equals(this.start) && b.equals(this.end)) {
            this.writePath(t);
         }

         if (a.equals(this.start)) {
            this.writePick(t, "StartPick", this.snapStart);
         }

         if (b.equals(this.end)) {
            this.writePick(t, "EndPick", this.snapEnd);
         }

         this.writeOneSide(t);
         t.putDouble("Clearance", Double.parseDouble(this.clearance));
         t.putString("Structure", this.structure.name());
         this.writeTerrain(t);
         GraphStorage.writeProfile(t, this.draftProfile());
         EditorNetwork.send(t);
      }
   }

   RoadRibbon selectedRibbon() {
      if (this.draft != null) {
         return this.draft;
      } else {
         for (UUID id : this.selection.keySet()) {
            CityEditor.Surface s = CityEditor.surface(id);
            if (s != null) {
               return s.ribbon();
            }
         }

         return null;
      }
   }

   CityEditor.Surface inspected() {
      for (UUID id : this.selection.keySet()) {
         CityEditor.Surface s = CityEditor.surface(id);
         if (s != null) {
            return s;
         }
      }

      return null;
   }

   void openBoundaries() {
      if (!this.mode.equals("边界 / 地形") && this.inspected() != null) {
         RoadGraph.Edge edge = this.inspected().segment().edge();
         this.leftBoundary = edge.leftBoundary();
         this.rightBoundary = edge.rightBoundary();
         this.terrainWork = edge.terrainWork();
      }

      this.mode = "边界 / 地形";
      this.boundaryPanel.open();
      this.init();
   }

   RoadGraph.Structure draftStructure() {
      return this.rampTool ? this.freeRamp.state.structure() : this.structure;
   }

   RoadJunctions.Hub selectedHub() {
      CityEditor.Surface surface = this.inspected();
      if (surface == null) {
         return null;
      } else {
         Collection<RoadJunctions.Hub> hubs = ContinuousCollision.hubs(this.mc.level);

         for (RoadJunctions.Hub hub : hubs) {
            if (hub.node().id().equals(this.focusedJunction) && hub.cuts().containsKey(surface.segment().edge().id())) {
               return hub;
            }
         }

         return hubs.stream().filter(h -> h.cuts().containsKey(surface.segment().edge().id())).findFirst().orElse(null);
      }
   }

   private RoadJunctions.Hub junctionAt(double x, double y) {
      Camera view = this.mc.gameRenderer.getMainCamera();
      Vec3 eye = view.getPosition();
      Vec3 dir = view.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
      Point3 origin = new Point3(eye.x, eye.y, eye.z);
      Point3 ray = new Point3(dir.x, dir.y, dir.z);
      Vec3 obstruction = this.xray ? null : this.pointing(x, y);
      double nearest = obstruction == null ? 510.0 : eye.distanceTo(obstruction) + 0.05;
      RoadJunctions.Hub closest = null;

      for (RoadJunctions.Hub hub : ContinuousCollision.hubs(this.mc.level)) {
         if (!hub.cuts().keySet().stream().noneMatch(this::eligible)) {
            for (RoadEnvelope.Deck face : hub.deck()) {
               double distance = face.ray(origin, ray);
               if (distance <= nearest) {
                  nearest = distance;
                  closest = hub;
               }
            }
         }
      }

      return closest;
   }

   private boolean junctionClick(double x, double y) {
      RoadJunctions.Hub hub = this.junctionAt(x, y);
      UUID id = hub == null ? null : hub.node().id();
      long now = Util.getMillis();
      boolean twice = id != null
         && id.equals(this.lastJunctionClick)
         && now - this.junctionClickTime <= 300L
         && Math.hypot(x - this.junctionClickX, y - this.junctionClickY) <= 4.0F * this.scale();
      this.lastJunctionClick = id;
      this.junctionClickX = x;
      this.junctionClickY = y;
      this.junctionClickTime = now;
      if (!twice) {
         return false;
      } else {
         this.lastJunctionClick = null;
         this.focusedJunction = id;
         this.selection.clear();

         for (UUID roadId : hub.cuts().keySet()) {
            CityEditor.Surface road = CityEditor.surface(roadId);
            if (road != null && this.eligible(roadId)) {
               this.selection.put(roadId, road.version());
            }
         }

         this.mode = "路口";
         this.init();
         return true;
      }
   }

   private void openInline() {
      if (this.singleRoad()) {
         try {
            CityEditor.Surface road = this.inspected();
            TollStation.Piece built = road.segment().edge().toll();
            TollStation.Config config = built == null ? InlineStation.defaults(road.segment()) : built.config();
            this.invalidate();
            this.draftId = UUID.randomUUID();
            this.mode = "路内收费站";
            this.inlinePanel.openInline(config, road.ribbon().length() / 2.0, built);
            this.status = built == null ? "已按连续道路定位站中心；可点选路面或输入里程" : "可调整整座收费站，预览后确认";
            this.init();
         } catch (IllegalArgumentException var4) {
            this.status = var4.getMessage();
            this.init();
         }
      }
   }

   void previewInline() {
      this.previewInline(false);
   }

   private void previewInline(boolean queue) {
      try {
         if (!this.inlinePanel.editing()) {
            this.inlinePanel.meter();
         }

         this.inlinePanel.config();
         this.batch(this.inlinePanel.editing() ? "refitToll" : "inlineToll", null, queue);
      } catch (IllegalArgumentException var3) {
         this.status = var3 instanceof NumberFormatException ? "请检查里程、车道和通行尺寸" : var3.getMessage();
      }
   }

   private void openToll() {
      this.reset();
      this.railMode = false;
      this.curved = false;
      this.circular = false;
      this.mode = "收费站";
      this.status = "选择收费站 A 端";
      if (this.structure.excavated()) {
         this.structure = RoadGraph.Structure.AUTO;
      }

      this.init();
   }

   void queueStation() {
      if (this.mode.equals("路内收费站")) {
         this.previewInline(true);
      } else if (this.start != null && this.end != null) {
         this.prepare(true);
         this.init();
      } else {
         this.status = "请先放置收费站 A、B 两端";
      }
   }

   void buildStation() {
      if (this.prepared() && !this.waiting) {
         this.submit();
      }
   }

   void stationCoordinates() {
      this.precise = true;
      this.init();
   }

   void cycleStationStructure() {
      this.structure = switch (this.structure) {
         case AUTO -> RoadGraph.Structure.GROUND;
         case GROUND -> RoadGraph.Structure.ELEVATED;
         default -> RoadGraph.Structure.AUTO;
      };
      this.invalidate();
      this.init();
   }

   void previewStation() {
      if (this.start != null && this.end != null) {
         this.prepare();
         this.init();
      } else {
         this.status = "请先放置收费站 A、B 两端";
      }
   }

   void inspectGantryRoad(CityEditor.Surface road) {
      // Only an explicit list selection starts a new edit against the current revision.
      this.selection.put(road.segment().edge().id(), road.version());
   }

   void openStoredSign(CityEditor.Surface road, int index) {
      this.invalidate();
      this.fixturePanel.open(new GantryPicking.Hit(road, index, null, null, null, 0.0));
      this.mode = "设施选择";
      this.status = "拖动调整位置，预览后确认";
      this.init();
   }

   void openGantryProperties(GantryPicking.Hit hit) {
      Point3 shift = this.fixturePanel.shift;
      int rotation = this.fixturePanel.rotation;
      Map<String, GuideSigns.Legend> words = this.fixturePanel.editedLegends();
      boolean hidden = this.fixturePanel.hidden();
      this.mode = "龙门架";
      this.gantryPanel.select(hit.index());
      this.gantryPanel.edited(shift, rotation, words, hidden);
      this.init();
   }

   boolean editingFixture() {
      return this.mode.equals("设施选择");
   }

   void leaveFixture() {
      this.mode = "框选";
      this.fixturePanel.hit = null;
      this.selection.clear();
      this.invalidate();
      this.status = "点选地面路灯等设施，或框选道路";
      this.init();
   }

   void previewFixture(String op, CompoundTag data) {
      this.turnEdit = data;
      this.batch(op, null);
      this.init();
   }

   private boolean grabFixture(double x, double y) {
      Camera cam = this.mc.gameRenderer.getMainCamera();
      Vec3 eye = cam.getPosition();
      Vec3 dir = cam.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
      GantryPicking.Hit hit = this.gantryAt(x, y);
      boolean editing = this.editingFixture();
      double distance = hit == null ? Double.POSITIVE_INFINITY : hit.distance();
      if (this.mode.equals("框选")) {
         Vec3 obstacle = this.pointing(x, y);
         double reach = obstacle == null ? 510.0 : eye.distanceTo(obstacle) + 0.03;
         Vec3 end = eye.add(dir.scale(Math.min(reach, distance)));
         StreetDecor decor = StreetDecorStore.client(this.mc.level).pick(eye, end);
         if (decor != null) {
            this.selection.clear();
            this.focusedJunction = null;
            this.invalidate();
            this.selectedDecor.begin(decor, x, y, eye.add(dir.scale(decor.hit(eye, end))).y);
            return true;
         }

         this.selectedDecor.clear();
      }

      if (editing && this.fixturePanel.hit != null) {
         Point3 shift = this.fixturePanel.shift;
         Point3 foot = this.fixturePanel.hit.foot();
         Point3 localEye = FacilityTransform.around(
            new Point3(eye.x - shift.x(), eye.y - shift.y(), eye.z - shift.z()), foot, -this.fixturePanel.rotation, new Point3(0.0, 0.0, 0.0)
         );
         Point3 localDir = FacilityTransform.rotateVector(new Point3(dir.x, dir.y, dir.z), -this.fixturePanel.rotation);
         double preview = GantryPicking.onTarget(
            this.fixturePanel.hit, new Vec3(localEye.x(), localEye.y(), localEye.z()), new Vec3(localDir.x(), localDir.y(), localDir.z())
         );
         Vec3 obstruction = this.pointing(x, y);
         boolean same = hit != null && hit.sameTarget(this.fixturePanel.hit);
         if (Double.isFinite(preview)
            && preview <= distance + 0.025
            && (same || preview <= (obstruction == null ? 510.0 : eye.distanceTo(obstruction) + 0.025))) {
            hit = this.fixturePanel.hit;
            distance = preview;
         }
      }

      if (hit == null) {
         return false;
      } else {
         if (!editing || hit != this.fixturePanel.hit) {
            this.invalidate();
            this.selection.clear();
            this.focusedJunction = null;
            if (!hit.gantry() && hit.lamp() == null) {
               for (UUID id : hit.hub().cuts().keySet()) {
                  CityEditor.Surface road = CityEditor.surface(id);
                  if (road != null) {
                     this.selection.put(id, road.version());
                  }
               }
            } else {
               this.selection.put(hit.road().segment().edge().id(), hit.road().version());
            }

            this.fixturePanel.open(hit);
            this.mode = "设施选择";
            this.status = "拖动调整位置，预览后确认";
            this.init();
         }

         Vec3 at = eye.add(dir.scale(distance));
         this.fixturePanel.begin(x, y, new Point3(at.x, at.y, at.z));
         return true;
      }
   }

   private boolean grabToll(double x, double y) {
      Camera view = this.mc.gameRenderer.getMainCamera();
      Vec3 eye = view.getPosition();
      Vec3 ray = view.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
      TollSelection.Hit target = TollSelection.closest(eye, ray, 510.0, this::eligible);
      if (target == null) {
         return false;
      } else {
         Vec3 obstacle = this.pointing(x, y);
         if (obstacle != null && eye.distanceTo(obstacle) + 0.04 < target.distance() && !TollSelection.ownCollision(target, obstacle)) {
            return false;
         } else {
            GantryPicking.Hit fixture = this.gantryAt(x, y);
            if (fixture != null && fixture.distance() < target.distance()) {
               return false;
            } else if (StreetDecorStore.client(this.mc.level).pick(eye, eye.add(ray.scale(target.distance()))) != null) {
               return false;
            } else {
               this.selectedDecor.clear();
               this.fixturePanel.hit = null;
               this.focusedJunction = null;
               this.selection.clear();
               this.selection.put(target.road().segment().edge().id(), target.road().version());
               this.openInline();
               return true;
            }
         }
      }
   }

   private GantryPicking.Hit gantryAt(double x, double y) {
      Camera view = this.mc.gameRenderer.getMainCamera();
      Vec3 eye = view.getPosition();
      Vec3 dir = view.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
      BlockHitResult block = this.mc.level.clip(new ContinuousCollision.FixtureRay(eye, eye.add(dir.scale(510.0)), this.camera));
      double reach = block.getType() == Type.BLOCK ? eye.distanceTo(block.getLocation()) : 510.0;
      Vec3 deck = ContinuousCollision.pick(this.mc.level, eye, dir, reach);
      GantryPicking.Hit target = GantryPicking.closest(eye, dir, deck == null ? reach : eye.distanceTo(deck) + 0.02, this::eligible, this.lampAssist);
      if (target == null) {
         return null;
      } else {
         Vec3 obstacle = this.pointing(x, y);
         return obstacle != null && !(eye.distanceTo(obstacle) + 0.03 >= target.distance()) && !GantryPicking.ownCollision(target, obstacle) ? null : target;
      }
   }

   Point3 gantryHover() {
      return this.inView(this.lastMouseX, this.lastMouseY) ? this.gantryStation(this.lastMouseX, this.lastMouseY) : null;
   }

   Point3 gantryStation(double x, double y) {
      CityEditor.Surface road = this.inspected();
      if (road == null) {
         return null;
      } else {
         Camera view = this.mc.gameRenderer.getMainCamera();
         Vec3 origin = view.getPosition();
         Vec3 ray = view.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
         Vec3 hit = this.pointing(x, y);
         double reach = hit == null ? 510.0 : origin.distanceTo(hit) + 0.08;
         List<ContinuousCollision.RoadHit> hits = ContinuousCollision.roadHits(this.mc.level, origin, ray, reach, this::eligible);
         if (hits.isEmpty()) {
            return null;
         } else {
            UUID picked = hits.get(0).id();
            if (!picked.equals(road.segment().edge().id())) {
               if (!this.mode.equals("路内收费站") || !this.inlinePanel.contains(picked)) {
                  return null;
               }

               road = CityEditor.surface(picked);
               if (road == null) {
                  return null;
               }
            }

            Vec3 at = origin.add(ray.scale(hits.get(0).distance()));
            return road.ribbon().station(Gantries.project(road.ribbon(), new Point3(at.x, at.y, at.z))).center();
         }
      }
   }

   void openSlip() {
      RoadJunctions.Hub hub = this.selectedHub();
      if (hub != null) {
         this.focusedJunction = hub.node().id();
         this.templateNode = this.focusedJunction;
         this.selection.clear();

         for (UUID id : hub.cuts().keySet()) {
            CityEditor.Surface road = CityEditor.surface(id);
            if (road != null) {
               this.selection.put(id, road.version());
            }
         }

         this.mode = "独立转弯车道";
         this.refreshSlip();
      }
   }

   private void refreshSlip() {
      this.invalidate();
      this.slipChoice = null;
      this.slipError = false;
      this.restoringSlip = false;
      RoadJunctions.Hub hub = this.selectedHub();
      this.slipChoices = hub == null
         ? List.of()
         : SlipTurns.choices(
            hub, this.selection.keySet().stream().map(CityEditor::surface).filter(Objects::nonNull).map(CityEditor.Surface::segment).toList(), this.slipLeft
         );
      this.status = this.slipChoices.isEmpty() ? "无可用近侧转向，驶出方向至少需要两条车道" : "点击驶入、驶出方向预览转弯车道";
      this.init();
   }

   private void slipControls() {
      int r = this.right();
      this.control(18, 96, 149, 26, this.slipLeft ? "靠左行驶 · 左转" : "靠右行驶 · 右转", true, () -> {
         this.slipLeft = !this.slipLeft;
         this.refreshSlip();
      });
      int index = 0;

      for (SlipTurns.Choice choice : this.slipChoices) {
         this.control(r + 13, 102 + 34 * index++, 190, 26, choice.label(), choice.equals(this.slipChoice), () -> {
            if (!this.waiting) {
               this.slipChoice = choice;
               this.slipError = false;
               this.restoringSlip = false;
               this.batch("slip", null);
               this.init();
            }
         });
      }

      if (this.selectedHub() != null && this.classicLaneGroup(this.selectedHub())) {
         this.control(r + 13, 102 + 34 * index++, 190, 26, "预览恢复普通路口", this.restoringSlip && this.lanePreviewReady(), () -> {
            if (!this.waiting) {
               this.invalidate();
               this.slipChoice = null;
               this.slipError = false;
               this.restoringSlip = true;
               this.batch("restoreSlip", null);
               this.init();
            }
         });
      }

      this.control(r + 13, 102 + 34 * index + 8, 190, 28, this.restoringSlip ? "确认恢复普通路口" : "确认转弯车道", true, this::submit).active = !this.waiting
         && (this.batchToken != null || this.queuedDraft != null && !this.reviewingSlip);
      this.toolbar(this.canvasWidth());
   }

   boolean selectedRing() {
      CityEditor.Surface s = this.inspected();
      return s != null && Roundabouts.ring(s.segment().edge().profile());
   }

   void openRoundabout() {
      CityEditor.Surface current = this.inspected();
      Map<UUID, Long> group = this.selectedRing() ? this.wholeSelection(this.selection) : Map.of();
      this.reset();
      this.selection.clear();
      this.ringCenter = null;
      this.editRing = null;
      this.railMode = false;
      this.ringPlanted = false;
      this.mode = "环岛";
      this.status = "在世界中点击环岛圆心";
      if (!group.isEmpty()) {
         List<RoadGraph.Segment> parts = group.keySet().stream().map(CityEditor::surface).filter(Objects::nonNull).map(CityEditor.Surface::segment).toList();

         try {
            this.ringCenter = Roundabouts.center(parts);
            RoadGraph.Edge edge = current.segment().edge();
            this.editRing = edge.alignment();
            this.ringRadius = String.format(Locale.ROOT, "%.2f", Roundabouts.radius(parts, this.ringCenter));
            this.ringLanes = Roundabouts.circulatingLanes(edge.profile());
            this.ringLeft = Roundabouts.left(edge.profile());
            this.ringRail = edge.profile().id().endsWith("_rail");
            this.ringPlanted = Roundabouts.planted(edge.profile());
            this.selection.putAll(group);
            this.status = "修改环岛后可预览";
         } catch (IllegalArgumentException var5) {
            this.mode = "框选";
            this.selection.putAll(group);
            this.status = var5.getMessage();
         }
      }

      this.init();
   }

   private void previewRoundabout() {
      if (this.ringCenter != null) {
         try {
            double radius = Double.parseDouble(this.ringRadius.trim());
            if (!Roundabouts.validRadius(radius)) {
               throw new IllegalArgumentException(Roundabouts.RADIUS_HELP);
            }

            this.batch("roundabout", null);
         } catch (IllegalArgumentException var3) {
            this.status = Roundabouts.RADIUS_HELP;
         }
      }
   }

   private void roundaboutControls() {
      int r = this.right();
      EditBox radius = this.field(r + 13, 111, 190, this.ringRadius, "环岛中心线半径");
      radius.setResponder(v -> {
         this.ringRadius = v;
         this.invalidate();
      });
      this.control(r + 13, 144, 190, 26, this.ringLanes + " 条环道车道", false, () -> {
         this.ringLanes = 3 - this.ringLanes;
         this.invalidate();
         this.init();
      });
      this.control(r + 13, 176, 190, 26, this.ringLeft ? "左侧通行" : "右侧通行", false, () -> {
         this.ringLeft = !this.ringLeft;
         this.invalidate();
         this.init();
      }).active = this.editRing == null;
      this.control(r + 13, 208, 190, 26, this.ringRail ? "外侧护栏 · 开" : "外侧护栏 · 关", this.ringRail, () -> {
         this.ringRail = !this.ringRail;
         this.invalidate();
         this.init();
      });
      this.control(r + 13, 240, 190, 26, this.ringPlanted ? "中央绿化 · 开" : "中央绿化 · 仅护栏", this.ringPlanted, () -> {
         this.ringPlanted = !this.ringPlanted;
         this.invalidate();
         this.init();
      });
      this.control(r + 13, 278, 190, 26, "预览环岛", false, this::previewRoundabout).active = this.ringCenter != null;
      this.control(r + 13, 310, 190, 28, this.editRing == null ? "确认建造环岛" : "确认修改环岛", true, this::submit).active =
         !this.waiting && (this.batchToken != null || this.ringJobReady());
      this.control(20, 111, 145, 26, "重新选圆心", false, () -> {
         this.ringCenter = null;
         this.invalidate();
         this.status = "在世界中点击环岛圆心";
         this.init();
      }).active = this.editRing == null;
      this.ringImpact.controls(this, 20, 164);
      this.toolbar(this.canvasWidth());
   }

   void openSignals() {
      this.mode = "路口信号";
      this.signalPanel.open();
   }

   void previewSignal(RoadJunctions.Hub hub, TrafficSignals value) {
      this.selection.clear();

      for (UUID id : hub.cuts().keySet()) {
         CityEditor.Surface road = CityEditor.surface(id);
         if (road != null) {
            this.selection.put(id, road.version());
         }
      }

      this.turnEdit = new CompoundTag();
      this.turnEdit.putUUID("Node", hub.node().id());
      this.turnEdit.put("Signal", GraphStorage.signals(value));
      this.batch("signal", null);
      this.returnToWorld();
   }

   void applyTurn(RoadJunctions.Hub hub, RoadJunctions.Turn option, boolean allowed) {
      if (hub == null) {
         this.setMessage("请先框选连接路口的道路");
      } else {
         this.selection.clear();

         for (UUID id : hub.cuts().keySet()) {
            CityEditor.Surface s = CityEditor.surface(id);
            if (s != null) {
               this.selection.put(id, s.version());
            }
         }

         this.turnEdit = new CompoundTag();
         this.turnEdit.putUUID("Node", hub.node().id());
         this.turnEdit.putBoolean("Auto", option == null);
         if (option != null) {
            this.turnEdit.put("Turn", GraphStorage.turn(option.key()));
            this.turnEdit.putBoolean("Enabled", allowed);
         }

         this.batch("turn", null);
         this.returnToWorld();
      }
   }

   private void toggleOneSide(RoadJunctions.Hub hub) {
      this.selection.clear();

      for (UUID id : hub.cuts().keySet()) {
         CityEditor.Surface s = CityEditor.surface(id);
         if (s != null) {
            this.selection.put(id, s.version());
         }
      }

      this.turnEdit = new CompoundTag();
      this.turnEdit.putUUID("Node", hub.node().id());
      this.turnEdit.putBoolean("OneSide", !hub.node().oneSide());
      this.batch("turn", null);
      this.returnToWorld();
   }

   private void saveSelectedSection() {
      CityEditor.Surface surface = this.inspected();
      if (this.selection.size() == 1 && surface != null && surface.version() == this.selection.get(surface.segment().edge().id())) {
         this.profile = surface.segment().edge().profile();
         this.bandIndex = 0;
         this.mode = "横截面";
         this.propertyMessage = "";
         this.naming = true;
         this.init();
      } else {
         this.status = "请重新选择一条道路";
      }
   }

   void applyGantry(CompoundTag edit) {
      if (!this.waiting) {
         if (!this.singleRoad()) {
            this.status = "请先选择一条道路";
            this.init();
         } else {
            // New fixtures use the road revision visible at placement, including a just-installed sign.
            if (!edit.hasUUID("FixtureId")) {
               CityEditor.Surface selected = this.inspected();
               this.selection.put(selected.segment().edge().id(), selected.version());
            }
            this.gantryEdit = edit;
            this.batch("gantry", null);
            this.waiting = true;
            this.status = "正在校验龙门架位置";
            this.init();
         }
      }
   }

   void returnToFacilities() {
      this.invalidate();
      this.mode = "设施";
      this.init();
   }

   void returnToWorld() {
      this.mode = "绘制";
      this.layerPanel = false;
      this.taperPanel.open = false;
      this.movingObjects = false;
      this.init();
   }

   void redraw() {
      this.init();
   }

   int logicalWidth() {
      return this.canvasWidth();
   }

   void setMessage(String message) {
      this.status = message;
   }

   String message() {
      return this.status;
   }

   EditBox field(int x, int y, int w, String value, String title) {
      EditBox box = new EditBox(EditorStyle.font(), x, y, w, 19, Component.literal(title));
      box.setMaxLength(100);
      box.setValue(value);
      return (EditBox)this.addRenderableWidget(box);
   }

   void positionFields(int mx, int my, int mw, int x, int y, int width, String title, String station, Consumer<String> save) {
      CityEditor.Surface road = this.inspected();
      if (road != null) {
         this.positionFields(road.ribbon(), mx, my, mw, x, y, width, title, station, save);
      }
   }

   void positionFields(RoadRibbon path, int mx, int my, int mw, int x, int y, int width, String title, String station, Consumer<String> save) {
      if (path != null) {
         EditBox meter = this.field(mx, my, mw, station, title);
         EditBox coords = this.field(x, y, width, "", "定位坐标 X Y Z");

         double initial;
         try {
            initial = Double.parseDouble(station);
         } catch (NumberFormatException var16) {
            initial = Double.NaN;
         }

         if (Double.isFinite(initial)) {
            coords.setValue(stationCoordinates(path, initial));
         }

         boolean[] updating = new boolean[]{false};
         meter.setResponder(value -> {
            save.accept(value);
            if (!updating[0]) {
               updating[0] = true;

               try {
                  double m = Double.parseDouble(value);
                  coords.setValue(Double.isFinite(m) ? stationCoordinates(path, m) : "");
               } catch (NumberFormatException var11x) {
                  coords.setValue("");
               } finally {
                  updating[0] = false;
               }

               this.clearTaperPreview();
            }
         });
         coords.setResponder(value -> {
            if (!updating[0]) {
               updating[0] = true;

               try {
                  meter.setValue(String.format(Locale.ROOT, "%.3f", Gantries.project(path, JobPanel.point(value))));
               } catch (IllegalArgumentException var9x) {
                  meter.setValue("");
               } finally {
                  updating[0] = false;
               }

               this.clearTaperPreview();
            }
         });
      }
   }

   private static String stationCoordinates(RoadRibbon path, double meter) {
      Point3 at = path.station(meter).center();
      return String.format(Locale.ROOT, "%.3f %.3f %.3f", at.x(), at.y(), at.z());
   }

   void applyBoundary(BoundaryMesh.Policy value, Double from, Double to) {
      BoundaryMesh.Policy old = this.editLeft ? this.leftBoundary : this.rightBoundary;
      BoundaryMesh.Policy newRule = from == null
         ? new BoundaryMesh.Policy(value.mode(), value.reach(), value.height(), value.material(), old.ranges())
         : old.paint(from, to, value);
      if (this.editLeft) {
         this.leftBoundary = newRule;
      } else {
         this.rightBoundary = newRule;
      }

      if (!this.selection.isEmpty() && this.draft == null) {
         this.boundaryEdit = new CompoundTag();
         this.boundaryEdit.put("Rule", GraphStorage.policy(value));
         this.boundaryEdit.putBoolean("Left", this.editLeft);
         this.boundaryEdit.putBoolean("TerrainWork", this.terrainWork);
         if (from != null) {
            this.boundaryEdit.putDouble("FromMeters", from);
            this.boundaryEdit.putDouble("ToMeters", to);
         }

         this.batch("boundary", null);
      } else {
         this.invalidate();
         if (this.end != null) {
            this.prepare();
         } else {
            this.status = "边界设置已应用至新路段";
         }
      }

      this.returnToWorld();
   }

   private float scale() {
      return this.height / 506.0F;
   }

   private int canvasWidth() {
      return Math.round(this.width / this.scale());
   }

   private int right() {
      return this.canvasWidth() - 227;
   }

   CrossSection draftProfile() {
      if (this.rampTool) {
         return this.freeRamp.state.profile();
      } else {
         return this.drawingProfile == null ? this.profile : this.drawingProfile;
      }
   }

   private boolean drawingJobReady() {
      return this.drawingJobPreview && this.queuedDraft != null && this.terrainPreview != null && this.terrainPreview.getString("Phase").equals("REVIEW");
   }

   private boolean ringJobReady() {
      return this.mode.equals("环岛") && this.queuedDraft != null && this.terrainPreview != null
         && this.terrainPreview.getString("Phase").equals("REVIEW") && !this.lanePreviewRoads.isEmpty();
   }

   boolean prepared() {
      return this.ringJobReady() || this.token != null || this.batchToken != null || this.freeRamp.active() && this.freeRamp.jobReady || this.drawingJobReady();
   }

   boolean busy() {
      return this.waiting;
   }

   private long nextRequest() {
      return this.request = REQUEST_SEQUENCE.incrementAndGet();
   }

   List<RoadPaint.Strip> draftMarkings() {
      if (this.mode.equals("收费站")) {
         return List.of();
      } else {
         CrossSection p = this.draftProfile();
         if (this.draft != this.lastPaintedDraft || p != this.lastPaintedProfile) {
            this.cachedPaint = RoadPaint.previewStrips(this.draft, p);
            this.lastPaintedDraft = this.draft;
            this.lastPaintedProfile = p;
         }

         return this.cachedPaint;
      }
   }

   EditorScreen(Minecraft mc) {
      super(Component.literal("城市道路编辑器"));
      this.mc = mc;
      this.bodyLease = EditorBodyGuard.acquire(mc);
      this.previous = mc.getCameraEntity();
      this.oldView = mc.options.getCameraType();
      this.oldHud = mc.options.hideGui;
      this.pivot = mc.player.position();
      this.yaw = mc.player.getYRot();
      this.camera = new Marker(EntityType.MARKER, mc.level);
      this.updateCamera();
      mc.setCameraEntity(this.camera);
      mc.options.setCameraType(CameraType.FIRST_PERSON);
      mc.options.hideGui = true;
   }

   int rightPanelHeight(int top) {
      return this.rightPanelBottom - top;
   }

   private int widgetBottom(int left, int right, int firstY, int lastY, int minimum) {
      int bottom = minimum;

      for (GuiEventListener child : this.children()) {
         if (child instanceof AbstractWidget widget
            && widget.visible
            && widget.getX() >= left
            && widget.getX() + widget.getWidth() <= right
            && widget.getY() >= firstY
            && widget.getY() < lastY) {
            bottom = Math.max(bottom, widget.getY() + widget.getHeight());
         }
      }

      return bottom;
   }

   protected void init() {
      this.buildControls();
      int r = this.right();
      int w = this.canvasWidth();
      int content = this.widgetBottom(r, w, 48, 459, 80);
      if (this.mode.equals("自动立交") && !this.placeTemplate && !this.styleList) {
         content = Math.max(content, 439);
      }

      if (this.junctionChild
         && !this.terrainDialog
         && !this.bridgePanel
         && !this.snapPanel
         && !this.precise
         && !this.naming
         && (this.drawingHud() || Set.of("环岛", "独立转弯车道", "路口信号", "逐车道连接图").contains(this.mode))) {
         int x = this.mode.equals("逐车道连接图") ? w - 205 : r + 13;
         if (content + 38 <= 459) {
            this.control(x, content + 6, this.mode.equals("逐车道连接图") ? 180 : 190, 24, "‹ 返回路口", false, this::backToJunction);
            content += 30;
         } else {
            for (GuiEventListener child : this.children()) {
               if (child instanceof Button b && b.getX() == r + 11 && b.getY() == 51) {
                  b.setWidth(107);
               }
            }

            this.control(r + 122, 51, 81, 25, "‹ 返回路口", false, this::backToJunction);
         }
      }

      this.rightPanelBottom = Math.min(459, content + 8);
      this.selectionPanelBottom = this.widgetBottom(10, 177, 182, 459, 200) + 8;
      this.libraryBottom = this.widgetBottom(10, 177, 48, this.catalog.isEmpty() ? 182 : 459, this.libraryClosed ? 75 : 171) + 8;
   }

   private void buildControls() {
      this.clearWidgets();
      this.clearanceBox = null;
      if (this.helpPanel) {
         this.helpControls();
      } else if (this.terrainDialog) {
         this.terrainControls();
      } else if (this.metro()) {
         this.metroPanel.controls();
         this.control(this.canvasWidth() - 34, 4, 29, 27, "×", false, this::onClose);
         this.toolbar(this.canvasWidth());
      } else if (this.zoning()) {
         this.zonePanel.controls();
         this.control(this.canvasWidth() - 34, 4, 29, 27, "×", false, this::onClose);
         this.toolbar(this.canvasWidth());
      } else if (this.parking()) {
         this.parkingPanel.controls();
         this.control(this.canvasWidth() - 34, 4, 29, 27, "×", false, this::onClose);
         this.toolbar(this.canvasWidth());
      } else if (this.mode.equals("植树")) {
         this.plantingPanel.controls();
         this.control(this.canvasWidth() - 34, 4, 29, 27, "×", false, this::onClose);
         this.toolbar(this.canvasWidth());
      } else if (this.mode.equals("标线")) {
         this.markingPanel.controls();
         this.control(this.canvasWidth() - 34, 4, 29, 27, "×", false, this::onClose);
         this.toolbar(this.canvasWidth());
      } else if (this.mode.equals("逐车道连接图")) {
         this.laneConnections.controls();
      } else if (this.mode.equals("施工任务")) {
         this.jobPanel.controls();
      } else if (this.mode.equals("独立转弯车道") && !this.terrainDialog) {
         this.slipControls();
      } else if (this.mode.equals("环岛") && !this.terrainDialog) {
         this.roundaboutControls();
      } else if (this.editingDecor()) {
         this.selectedDecor.controls();
      } else if (this.editingFixture()) {
         this.fixturePanel.controls();
      } else if (this.mode.equals("龙门架")) {
         this.gantryPanel.controls();
      } else if (this.bridgePanel) {
         this.bridgeControls();
      } else if (this.precise) {
         this.preciseControls();
      } else if (this.snapPanel) {
         this.snapControls();
      } else if (this.naming) {
         this.nameControls();
      } else if (this.roadPresets != null) {
         this.roadPresets.controls(this.canvasWidth());
      } else if (this.mode.equals("横截面")) {
         this.sectionControls();
      } else if (this.freeRamp.active()) {
         this.freeRamp.controls();
      } else if (this.mode.equals("边界 / 地形")) {
         this.boundaryPanel.controls();
      } else {
         int r = this.right();
         int w = this.canvasWidth();
         this.control(r - 90, 51, 83, 26, "视角 " + Math.floorMod(Math.round(this.yaw), 360) + "°", false, () -> {
            this.yaw = (this.yaw + 15.0F) % 360.0F;
            this.updateCamera();
            this.init();
         });
         this.control(w - 34, 4, 29, 27, "×", false, this::onClose);
         if (this.designScreen()) {
            this.designControls(r);
            this.toolbar(w);
         } else if (this.speedPanel && this.mode.equals("框选")) {
            this.roadPropertyControls();
            this.toolbar(w);
         } else {
            if (this.mode.equals("路口信号")) {
               this.signalPanel.controls(r);
            } else if (this.mode.equals("收费站")) {
               this.tollPanel.controls(r);
            } else if (this.mode.equals("路内收费站")) {
               this.inlinePanel.controls(r);
            } else {
               this.control(14, 51, 158, 28, this.libraryClosed ? "道路库  ▸" : "道路库  ▾", false, () -> {
                  this.libraryClosed = !this.libraryClosed;
                  this.init();
               });
               if (!this.libraryClosed && !this.rampTool) {
                  this.control(21, 88, 68, 28, "普通", !this.railMode && this.libraryGroup.equals("普通"), () -> this.catalog("普通"));
                  this.control(96, 88, 68, 28, "高速", !this.railMode && this.libraryGroup.equals("高速"), () -> this.catalog("高速"));
                  this.control(21, 122, 68, 28, "铁路", this.railMode, () -> {
                     this.catalog = "";
                     this.mode = "绘制";
                     this.railMode = true;
                     this.reset();
                     this.status = "点击实轨选择整段 · Shift 可手选机械动力端点";
                     this.init();
                  }).active = RailSelection.available();
                  this.control(96, 122, 68, 28, "预设", !this.railMode && this.libraryGroup.equals("自定义"), () -> this.catalog("自定义"));
                  if (!this.catalog.isEmpty()) {
                     this.catalogControls();
                  }
               }

               this.control(
                  r + 11,
                  51,
                  193,
                  28,
                  this.movingObjects
                     ? "平移所选道路"
                     : (
                        this.taperPanel.open
                           ? "主路车道合流"
                           : (this.layerPanel ? "多层选择" : (this.mode.equals("节点") ? "节点属性" : (this.propertiesClosed ? "绘制属性  ▸" : "绘制属性  ▾")))
                     ),
                  false,
                  () -> {
                     this.propertiesClosed = !this.propertiesClosed;
                     this.init();
                  }
               );
               if (!this.propertiesClosed && this.movingObjects) {
                  EditBox offset = this.field(r + 13, 115, 190, this.moveOffset, "平移 X Y Z");
                  offset.setResponder(value -> {
                     this.moveOffset = value;
                     this.invalidate();
                  });
                  this.control(r + 13, 158, 188, 27, "预览平移", true, () -> {
                     try {
                        Point3 delta = JobPanel.point(offset.getValue());
                        if (delta.distance(new Point3(0.0, 0.0, 0.0)) == 0.0) {
                           throw new IllegalArgumentException("请输入平移距离");
                        }

                        this.batch("move", delta);
                     } catch (IllegalArgumentException var3x) {
                        this.status = "请填写 X Y Z 的平移距离";
                     }
                  });
                  this.control(r + 13, 208, 188, 27, "确认变更", true, this::submit).active = this.batchToken != null && !this.waiting;
               }

               if (!this.propertiesClosed && this.taperPanel.open) {
                  this.taperPanel.controls(r);
               }

               if (!this.propertiesClosed && this.layerPanel) {
                  this.layerControls(r);
               }

               if (!this.propertiesClosed && !this.movingObjects && !this.layerPanel && !this.taperPanel.open && this.railMode) {
                  this.railControls(r);
               }

               if (!this.propertiesClosed && !this.movingObjects && !this.layerPanel && !this.taperPanel.open && !this.railMode && !this.rampTool) {
                  this.control(
                        r + 13,
                        108,
                        190,
                        27,
                        this.constrainedParallel() ? "线型 · 跟随参考道路" : (this.circular ? "三点圆弧" : (this.curved ? "自由曲线" : "直线")),
                        false,
                        () -> {
                           if (!this.waiting) {
                              if (!this.curved) {
                                 this.curved = true;
                              } else if (!this.circular) {
                                 this.circular = true;
                              } else {
                                 this.curved = false;
                                 this.circular = false;
                              }

                              this.reset();
                              this.init();
                           }
                        }
                     )
                     .alignLeft()
                     .active = !this.constrainedParallel();
                  this.control(
                     r + 13,
                     161,
                     90,
                     27,
                     this.fixedY == null ? String.format(Locale.ROOT, "%+.1f m", this.relativeHeight) : String.format(Locale.ROOT, "Y %.2f", this.fixedY),
                     false,
                     () -> {
                        this.showClearance = this.structureMenu || !this.showClearance;
                        this.structureMenu = false;
                        this.init();
                     }
                  );
                  this.control(r + 108, 161, 95, 27, this.structureSummary(), false, () -> {
                     this.showClearance = true;
                     this.structureMenu = true;
                     this.init();
                  });
                  if (this.showClearance) {
                     this.control(r + 108, 139, 95, 20, "退出高度 / 结构", false, this::closeHeightSettings);
                  }

                  this.control(r + 13, 214, 190, 27, this.snapSummary(), false, () -> {
                     this.snapPanel = true;
                     this.init();
                  }).alignLeft();
                  this.control(r + 13, 267, 190, 27, "自适应边界", false, this::openBoundaries).alignLeft();
                  this.control(r + 13, 312, 90, 28, this.batchToken == null && !this.nodeReview.active() ? "建造" : "确认变更", true, this::submit).active = (
                        this.token != null
                           || this.batchToken != null
                           || this.queuedDraft != null
                              && (!this.nodeReview.active() || this.nodeReview.ready())
                              && (!this.drawingJobPreview || this.drawingJobReady())
                     )
                     && !this.waiting;
                  this.control(r + 111, 312, 92, 28, "取消", false, () -> {
                     if (!this.waiting) {
                        this.reset();
                        this.init();
                     }
                  });
                  if (!this.rampTool && this.mode.equals("绘制") && !this.showClearance) {
                     this.control(r + 13, 353, 90, 24, "水平", this.levelLocked, this::toggleLevel).active = !this.waiting && !this.constrainedParallel();
                     this.control(r + 111, 353, 92, 24, "端点坐标", false, () -> {
                        this.precise = true;
                        this.init();
                     }).active = !this.waiting && !this.constrainedParallel();
                     this.control(
                           r + 13,
                           383,
                           190,
                           24,
                           "正方向校准 · " + (this.cardinalStraight ? "开" : "关"),
                           this.cardinalStraight && !this.curved,
                           this::toggleCardinalStraight
                        )
                        .active = !this.waiting && !this.curved && !this.constrainedParallel();
                     if (this.accessDraft != null && DrawnAccess.singleLane(this.accessDraft.profile())) {
                        CrossSection.Flow flow = this.accessDraft.backwards()
                           ? TrafficDirections.reversed(this.accessDraft.profile().oneWayFlow())
                           : this.accessDraft.profile().oneWayFlow();
                        boolean leavingGround = this.accessDraft.targetAtStart() == (this.accessDraft.profile().oneWayFlow() == CrossSection.Flow.REVERSE);
                        String direction = flow == CrossSection.Flow.FORWARD ? "正向" : "反向";
                        this.control(
                              r + 13,
                              413,
                              190,
                              24,
                              "地面" + (leavingGround ? "汇出" : "汇入") + " · " + direction + (this.accessGroundFlow == CrossSection.Flow.NONE ? " (自动)" : ""),
                              this.accessGroundFlow != CrossSection.Flow.NONE,
                              this::cycleAccessDirection
                           )
                           .active = !this.waiting;
                     }
                  }

                  if (this.showClearance && this.structureMenu) {
                     this.structureChoices(r);
                  } else if (this.showClearance) {
                     this.clearanceBox = new EditBox(EditorStyle.font(), r + 88, 358, 114, 19, Component.literal("净空"));
                     this.clearanceBox.setMaxLength(12);
                     this.clearanceBox.setValue(this.railMode ? this.railClearance : this.clearance);
                     this.clearanceBox.setResponder(s -> {
                        if (this.railMode) {
                           this.railClearance = s;
                        } else {
                           this.clearance = s;
                        }

                        this.invalidate();
                        if (this.end != null) {
                           this.prepare();
                        }
                     });
                     this.addRenderableWidget(this.clearanceBox);
                     EditBox y = this.field(
                        r + 13, 385, 77, this.heightInput == null ? String.format(Locale.ROOT, "%.2f", this.referenceY()) : this.heightInput, "整段路面 Y"
                     );
                     y.setResponder(v -> this.heightInput = v);
                     this.control(r + 94, 383, 54, 24, "锁定 Y", false, () -> {
                        try {
                           this.applyHeight(Double.parseDouble(y.getValue()));
                        } catch (NumberFormatException var3x) {
                           this.status = "请输入世界 Y 坐标";
                        }
                     });
                     this.control(r + 151, 383, 51, 24, "随地形", this.fixedY == null, () -> {
                        this.levelLocked = this.levelFromFirst = this.heightSnap = this.pickingHeight = false;
                        this.fixedY = null;
                        this.heightInput = null;
                        this.status = "后续落点跟随地形";
                        this.init();
                     });
                     this.control(r + 13, 412, 45, 22, "−1 m", false, () -> this.applyHeight(this.referenceY() - 1.0));
                     this.control(r + 62, 412, 45, 22, "+1 m", false, () -> this.applyHeight(this.referenceY() + 1.0));
                     this.control(r + 111, 412, 91, 22, "精确坐标", false, () -> {
                        this.precise = true;
                        this.init();
                     }).active = !this.constrainedParallel();
                     this.control(r + 13, 437, 89, 20, "地形偏移 −1", false, () -> {
                        this.levelLocked = this.levelFromFirst = this.heightSnap = this.pickingHeight = false;
                        this.fixedY = null;
                        this.heightInput = null;
                        this.relativeHeight--;
                        this.init();
                     });
                     this.control(r + 111, 437, 91, 20, "地形偏移 +1", false, () -> {
                        this.levelLocked = this.levelFromFirst = this.heightSnap = this.pickingHeight = false;
                        this.fixedY = null;
                        this.heightInput = null;
                        this.relativeHeight++;
                        this.init();
                     });
                  }
               }
            }

            this.toolbar(w);
            if (this.catalog.isEmpty() && (this.mode.equals("框选") || this.mode.equals("节点"))) {
               this.selectionControls();
            }
         }
      }
   }

   private String forceLabel() {
      return ForceBuild.enabled() ? "强制建造·开" : "强制建造·关";
   }

   void policyChanged(boolean refresh) {
      if (refresh && !this.waiting) {
         this.invalidate(true);
         this.metroPanel.forgetPreview();
         this.status = ForceBuild.enabled() ? "全局强制建造已开启 · 允许重叠与冲突" : "全局强制建造已关闭 · 恢复常规检查";
      }
      this.init();
   }

   private void changePolicy() {
      CompoundTag request = EditorNetwork.message("setForceBuild");
      request.putBoolean("Enabled", !ForceBuild.enabled());
      request.putLong("Request", this.request);
      EditorNetwork.send(request);
   }

   void toolbar(int w) {
      String[] names = this.secondPage
         ? new String[]{"设施", "标线", "停车场", "植树", "划区", "地铁", "施工任务", "撤销", "重做", this.forceLabel()}
         : new String[]{"绘制", "路口", "匝道", "自动立交", "选择", "横截面", "边界 / 地形", "节点"};
      int bw = (w - 66) / names.length;
      this.control(5, 469, 23, 29, "‹", false, () -> {
         this.secondPage = !this.secondPage;
         this.init();
      });
      this.control(w - 29, 469, 23, 29, "›", false, () -> {
         this.secondPage = !this.secondPage;
         this.init();
      });

      for (int i = 0; i < names.length; i++) {
         String name = names[i];
         if (this.secondPage && i == names.length - 1) {
            var button = this.control(33 + i * bw, 469, bw - 3, 29, name, ForceBuild.enabled(), this::changePolicy);
            button.active = CityEditor.managesPolicy && !this.waiting;
            button.setTooltip(Tooltip.create(Component.literal(CityEditor.managesPolicy
               ? "全存档强制建造 · 允许重叠、净空和地形冲突。仍需建造权限。切换后请重新预览。"
               : "全局建造设置 · 仅世界所有者或服务器管理员可切换")));
            continue;
         }
         boolean active = name.equals("匝道") ? this.rampTool : (name.equals("选择") ? this.mode.equals("框选") : name.equals(this.mode) && !this.rampTool);
         this.control(33 + i * bw, 469, bw - 3, 29, name, active, () -> this.navigate(name))
            .tool(
               this.secondPage
                     && !name.equals("设施")
                     && !name.equals("标线")
                     && !name.equals("停车场")
                     && !name.equals("植树")
                     && !name.equals("划区")
                     && !name.equals("地铁")
                  ? ""
                  : name
            );
      }

      if (this.drawingHud()) {
         this.control(w - 221, 5, 47, 25, "帮助", this.helpPanel, () -> {
            this.helpPanel = !this.helpPanel;
            this.helpPage = this.freeRamp.active() ? 0 : 3;
            this.init();
         });
         this.control(w - 170, 5, 27, 25, "−", false, () -> this.cameraSpeed(-1)).active = cameraSpeed > 0;
         this.control(w - 141, 5, 70, 25, "移速 ×" + new DecimalFormat("0.##").format(CAMERA_SPEEDS[cameraSpeed]), false, () -> {
            cameraSpeed = 2;
            this.init();
         });
         this.control(w - 69, 5, 27, 25, "+", false, () -> this.cameraSpeed(1)).active = cameraSpeed + 1 < CAMERA_SPEEDS.length;
      }
   }

   private void navigate(String name) {
      this.junctionChild = false;
      if (!this.waiting) {
         if (name.equals("撤销") || name.equals("重做")) {
            this.history(name.equals("撤销"));
         } else if (name.equals("施工任务")) {
            this.openJobs();
         } else {
            if (this.rampTool) {
               this.profile = this.basicProfile;
            }

            this.lampAssist = false;
            boolean enteringRamp = name.equals("匝道");
            this.reset();
            this.speedPanel = false;
            this.rampTool = enteringRamp;
            this.railMode = false;
            this.layerPanel = false;
            this.taperPanel.open = false;
            this.movingObjects = false;
            this.catalog = "";
            this.lastJunctionClick = null;
            this.showHistory = false;
            this.showClearance = false;
            if (enteringRamp) {
               this.basicProfile = this.profile;
               this.profile = FreeRampSession.standardProfile(1);
               this.mode = "绘制";
               this.libraryGroup = "匝道";
               this.curved = false;
               this.circular = false;
               this.relativeHeight = 0.0;
               this.structure = RoadGraph.Structure.AUTO;
               this.freeRamp.begin();
            } else {
               if (name.equals("边界 / 地形")) {
                  this.openBoundaries();
                  return;
               }

               this.mode = name.equals("选择") ? "框选" : name;
               if (name.equals("选择")) {
                  this.status = "拖动地面路灯等设施 · 按住 Shift 可跳过设施选择";
               }

               if (this.metro()) {
                  this.selection.clear();
                  this.metroPanel.enter();
               }

               if (this.zoning()) {
                  this.selection.clear();
                  this.zonePanel.enter();
               }

               if (this.parking()) {
                  this.selection.clear();
                  this.parkingPanel.clear();
               }

               if (name.equals("植树")) {
                  this.selection.clear();
                  this.plantingPanel.clear();
                  this.status = "左键绘制区域顶点 · 右键撤回上一点";
               }

               if (name.equals("标线")) {
                  this.selection.clear();
                  this.markingPanel.clear();
                  this.status = "按住左键拖框，只选同一根车道分界线的一段";
               }

               if (name.equals("自动立交")) {
                  this.styleList = this.templateRoadPanel = false;
                  this.selection.clear();
                  this.resetPairs();
                  this.templateCenter = null;
                  this.status = this.placeTemplate ? "点选模板中心" : this.interchangeSelectionHint();
               }

               if (name.equals("绘制")) {
                  this.libraryGroup = "普通";
               }
            }

            this.init();
         }
      }
   }

   private void junctionChild(Runnable open) {
      this.parentRoads.clear();
      this.parentRoads.putAll(this.selection);
      this.parentJunction = this.focusedJunction;
      this.junctionChild = true;
      open.run();
   }

   private void backToJunction() {
      this.invalidate();
      this.waiting = false;
      this.junctionChild = false;
      this.taperPanel.open = false;
      this.terrainDialog = false;
      this.showClearance = this.structureMenu = this.layerPanel = false;
      this.mode = "路口";
      this.selection.clear();

      for (UUID id : this.parentRoads.keySet()) {
         CityEditor.Surface surface = CityEditor.surface(id);
         if (surface != null) {
            this.selection.put(id, surface.version());
         }
      }

      this.focusedJunction = this.parentJunction;
      this.status = "点选路口中心或一条接入道路";
      this.init();
   }

   void laneDraftChanged() {
      this.invalidate();
      this.status = "连接已更改，预览后可保存";
      this.init();
   }

   void previewLaneRules(Map<RoadGraph.TurnKey, Boolean> changes) {
      RoadJunctions.Hub hub = this.selectedHub();
      if (!this.reviewingSlip && hub != null && (!changes.isEmpty() || this.classicLaneGroup(hub))) {
         if (this.lanePreviewReady()) {
            this.submit();
         } else {
            this.selection.clear();

            for (UUID id : hub.cuts().keySet()) {
               CityEditor.Surface surface = CityEditor.surface(id);
               if (surface != null) {
                  this.selection.put(id, surface.version());
               }
            }

            this.turnEdit = new CompoundTag();
            this.turnEdit.putUUID("Node", hub.node().id());
            ListTag rows = new ListTag();
            changes.forEach((key, value) -> {
               CompoundTag row = GraphStorage.turn(key);
               row.putBoolean("Enabled", value);
               rows.add(row);
            });
            this.turnEdit.put("Turns", rows);
            this.batch("turn", null);
         }
      }
   }

   boolean classicLaneGroup(RoadJunctions.Hub hub) {
      if (hub != null && !hub.cuts().isEmpty()) {
         CityEditor.Surface first = CityEditor.surface(hub.cuts().keySet().iterator().next());
         if (first != null && first.segment().edge().form() != null) {
            RoadForm group = first.segment().edge().form();
            return group.kind() == RoadForm.Kind.CLASSIC_ARM && hub.cuts().keySet().stream().allMatch(id -> {
               CityEditor.Surface road = CityEditor.surface(id);
               return road != null && road.segment().edge().form() != null && group.group().equals(road.segment().edge().form().group());
            });
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   boolean lanePreviewReady() {
      return this.batchToken != null || this.queuedDraft != null && !this.reviewingSlip;
   }

   private void streetDecorClick(double x, double y) {
      Vec3 end = this.pointing(x, y);
      CompoundTag msg = EditorNetwork.message("streetDecor");
      if (this.removingDecor) {
         Camera cameraView = this.mc.gameRenderer.getMainCamera();
         Vec3 eye = cameraView.getPosition();
         Vec3 ray = cameraView.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
         StreetDecor hit = StreetDecorStore.client(this.mc.level).pick(eye, eye.add(ray.scale(end == null ? 510.0 : eye.distanceTo(end) + 0.05)));
         if (hit == null) {
            this.status = "光标处没有可移除的装饰设施";
            return;
         }

         msg.putUUID("Remove", hit.id);
      } else {
         if (this.decorPreview == null) {
            this.status = "请点击已载入的地面或路面";
            return;
         }

         if (this.decorKind == StreetDecor.Kind.CUSTOM) {
            msg.putString("Model", this.modelId);
         }

         if (this.decorKind == StreetDecor.Kind.BOOM_GATE) {
            msg.putString("GateMode", this.gateMode.name());
            msg.putString("GateTravel", this.gateTravel.name());
         }

         msg.putString("Kind", this.decorKind.name());
         msg.putInt("Rotation", this.decorRotation);
         msg.put("Foot", GraphStorage.point(this.decorPreview.foot));
      }

      msg.putLong("Request", this.nextRequest());
      this.waiting = true;
      EditorNetwork.send(msg);
   }

   private void designControls(int r) {
      if (this.blockMode()) {
         this.control(r + 13, 100, 190, 26, this.blockTool.snapping ? "吸附表面 · 开" : "吸附表面 · 关", this.blockTool.snapping, () -> {
            this.blockTool.toggleSnap();
            this.init();
         });
         this.control(r + 13, 132, 190, 26, "旋转 90°", false, () -> this.blockTool.rotate(1));
         this.control(r + 13, 164, 190, 26, this.blockTool.removing ? "切换为放置" : "拆除贴面装饰", this.blockTool.removing, () -> {
            this.blockTool.removing = !this.blockTool.removing;
            this.blockTool.clear();
            this.init();
         });
         this.control(r + 13, 196, 91, 26, "撤销装饰", false, () -> this.blockTool.history(true));
         this.control(r + 112, 196, 91, 26, "重做装饰", false, () -> this.blockTool.history(false));
         if (this.mc.player.isCreative()) {
            EditBox source = this.field(r + 13, 229, 190, this.blockTool.registryId, "方块注册名");
            source.setMaxLength(256);
            source.setHint(Component.literal("手持方块 / 输入注册名"));
            source.setResponder(this.blockTool::registry);
         }

         this.control(r + 13, this.mc.player.isCreative() ? 256 : 228, 190, 26, "‹ 返回设施", false, this::returnToFacilities);
      } else if (this.modelMenu()) {
         FacilityCatalog.Catalog catalog = FacilityCatalog.current();
         List<FacilityModel> models = List.copyOf(catalog.byId().values());
         int pages = Math.max(1, (models.size() + 7) / 8);
         this.modelPage = Math.min(this.modelPage, pages - 1);

         for (int i = this.modelPage * 8; i < Math.min(models.size(), (this.modelPage + 1) * 8); i++) {
            FacilityModel model = models.get(i);
            String title = model.name;
            if (models.stream().filter(m -> m.name.equals(model.name)).count() > 1L) {
               title = title + " · " + model.source;
            }

            this.control(r + 13, 91 + i % 8 * 32, 190, 26, title, model.id.equals(this.modelId), () -> {
               this.modelId = model.id;
               this.decorKind = StreetDecor.Kind.CUSTOM;
               this.mode = "其他设施";
               this.removingDecor = false;
               this.decorHeight = null;
               this.decorPreview = null;
               this.status = model.name + " · " + this.facilityMoveHint();
               this.init();
            });
         }

         if (pages > 1) {
            this.control(r + 13, 350, 91, 26, "‹ 上一页", false, () -> {
               this.modelPage--;
               this.init();
            }).active = this.modelPage > 0;
            this.control(r + 112, 350, 91, 26, "下一页 ›", false, () -> {
               this.modelPage++;
               this.init();
            }).active = this.modelPage + 1 < pages;
         }

         this.control(r + 13, 384, 190, 26, "重新读取模型", false, () -> {
            FacilityCatalog.reload();
            this.init();
         });
         this.control(r + 13, 416, 190, 26, "‹ 返回其他设施", false, () -> {
            this.mode = "其他设施";
            this.init();
         });
      } else if (this.decorMode()) {
         int cell = 0;

         for (StreetDecor.Kind kind : StreetDecor.Kind.FURNITURE) {
            this.control(r + 13 + cell % 2 * 99, 91 + cell / 2 * 32, 91, 26, kind.label, !this.removingDecor && kind == this.decorKind, () -> {
               this.decorKind = kind;
               this.removingDecor = false;
               this.decorPreview = null;
               this.decorHeight = null;
               this.status = this.facilityMoveHint() + " · " + this.decorUseHint(kind);
               this.init();
            }).active = !this.waiting;
            cell++;
         }

         this.control(r + 13, 91 + cell / 2 * 32, 190, 26, "自定义", !this.removingDecor && this.decorKind == StreetDecor.Kind.CUSTOM, () -> {
            this.mode = "自定义设施";
            this.decorPreview = null;
            this.modelPage = 0;
            this.init();
         }).active = !this.waiting;
         int y = 97 + (cell / 2 + 1) * 32;
         if (this.decorKind == StreetDecor.Kind.BOOM_GATE) {
            boolean auto = this.gateMode == BoomGate.Mode.NEARBY;
            if (auto) {
               this.control(r + 141, y, 62, 25, this.gateTravel.label, false, () -> {
                  this.gateTravel = this.gateTravel.next();
                  this.status = "箭头表示允许通行的方向";
                  this.init();
               });
            }

            this.control(r + 13, y, auto ? 124 : 190, 25, "道闸 · " + this.gateMode.label, false, () -> {
               this.gateMode = this.gateMode.next();
               this.status = this.gateMode.label;
               this.init();
            });
            y += 29;
         }

         this.control(r + 13, y, 91, 26, "↶ 15°", false, () -> {
            this.decorRotation = (this.decorRotation + 23) % 24;
            this.decorPreview = null;
            this.init();
         });
         this.control(r + 112, y, 91, 26, "15° ↷", false, () -> {
            this.decorRotation = (this.decorRotation + 1) % 24;
            this.decorPreview = null;
            this.init();
         });
         this.control(r + 13, y + 36, 190, 26, this.facilitySnapLabel(), this.facilitySnap, () -> {
            this.toggleFacilitySnap();
            this.status = this.facilityMoveHint();
            this.init();
         });
         this.control(r + 13, y + 72, 190, 26, "移除设施", this.removingDecor, () -> {
            this.removingDecor = !this.removingDecor;
            this.decorPreview = null;
            this.init();
         }).active = !this.waiting;
         this.control(r + 13, y + 108, 190, 26, "‹ 返回设施", false, this::returnToFacilities).active = !this.waiting;
      } else if (this.mode.equals("设施")) {
         this.control(r + 13, 91, 190, 27, "新建龙门架 / 指路牌", false, () -> {
            this.mode = "龙门架";
            this.status = "点选安装位置，或从左侧列表编辑已有标牌";
            this.gantryPanel.select(-1);
         }).active = this.singleRoad();
         this.control(r + 13, 127, 190, 27, "独立收费站", false, this::openToll);
         this.control(r + 13, 164, 190, 27, "路内收费站", false, this::openInline).active = this.singleRoad();
         this.control(r + 13, 201, 190, 27, "其他设施", false, () -> {
            this.mode = "其他设施";
            this.removingDecor = false;
            this.decorPreview = null;
            this.status = this.facilityMoveHint() + " · " + this.decorUseHint(this.decorKind);
            this.init();
         });
         this.control(r + 13, 238, 190, 27, "贴面装饰", false, () -> {
            this.mode = "贴面装饰";
            this.blockTool.clear();
            this.init();
         });
         this.control(r + 13, 275, 190, 27, "移动地面路灯 · 选择", false, () -> {
            this.secondPage = false;
            this.navigate("选择");
            this.lampAssist = true;
            this.status = "地面灯杆点选范围已放大 · 按住 Shift 可跳过设施选择";
         }).active = !this.waiting;
      } else if (this.mode.equals("路口")) {
         RoadJunctions.Hub hub = this.selectedHub();
         this.control(r + 13, 91, 190, 26, this.selectedRing() ? "编辑环岛" : "环岛", false, () -> this.junctionChild(this::openRoundabout));
         this.control(r + 13, 125, 190, 26, "独立近侧转弯", false, () -> this.junctionChild(this::openSlip)).active = hub != null;
         this.control(r + 13, 159, 190, 26, "路口信号", false, () -> this.junctionChild(this::openSignals)).active = hub != null;
         this.control(r + 13, 193, 190, 25, "自动生成车道连接", false, () -> this.junctionChild(() -> this.applyTurn(hub, null, false))).active = hub != null;
         this.control(
               r + 13, 261, 190, 25, hub != null && hub.node().oneSide() ? "恢复全向路口" : "设为单边路口", false, () -> this.junctionChild(() -> this.toggleOneSide(hub))
            )
            .active = hub != null && (hub.cuts().size() == 3 || hub.node().oneSide());
         this.control(r + 13, 227, 190, 26, "逐车道连接图", false, () -> this.junctionChild(() -> {
            this.laneConnections.open();
            this.mode = "逐车道连接图";
            this.init();
         })).active = hub != null;
      } else if (this.templateRoadPanel && this.placeTemplate) {
         InterchangeLayout.MainRoad selected = this.selectedTemplateRoad();
         InterchangeLayout.Options options = this.templateOptions().get(selected.id());
         boolean derivedLower = DiamondLayout.matches(this.interchangeStyle) && selected.id().equals("main_2");
         this.control(r + 13, 88, 190, 27, selected.label(), true, () -> {
            List<InterchangeLayout.MainRoad> roads = InterchangeLayout.mainRoads(this.interchangeStyle);
            this.templateRoad = roads.get((roads.indexOf(selected) + 1) % roads.size()).id();
            this.init();
         }).active = !this.waiting;
         this.control(
               r + 13,
               137,
               190,
               28,
               "道路类型 · " + (options.roadClass() == CrossSection.RoadClass.HIGHWAY ? "高速" : "普通道路"),
               false,
               () -> {
                  CrossSection.RoadClass type = options.roadClass() == CrossSection.RoadClass.HIGHWAY
                     ? CrossSection.RoadClass.ORDINARY
                     : CrossSection.RoadClass.HIGHWAY;
                  this.updateTemplateRoad(
                     new InterchangeLayout.Options(
                        options.lanes(), type, options.divider(), type == CrossSection.RoadClass.ORDINARY, options.walk(), options.cycle()
                     )
                  );
               }
            )
            .active = !this.waiting && !derivedLower;
         this.control(
               r + 13,
               174,
               190,
               28,
               "双向共 " + options.lanes() + " 车道",
               false,
               () -> this.updateTemplateRoad(
                  new InterchangeLayout.Options(
                     options.lanes() == 8 ? 2 : options.lanes() + 2, options.roadClass(), options.divider(), options.lights(), options.walk(), options.cycle()
                  )
               )
            )
            .active = !this.waiting && !derivedLower;
         this.control(
               r + 13,
               223,
               190,
               28,
               "中央分隔 · " + options.divider().label,
               false,
               () -> {
                  InterchangeLayout.Divider[] choices = InterchangeLayout.Divider.values();
                  this.updateTemplateRoad(
                     new InterchangeLayout.Options(
                        options.lanes(),
                        options.roadClass(),
                        choices[(options.divider().ordinal() + 1) % choices.length],
                        options.lights(),
                        options.walk(),
                        options.cycle()
                     )
                  );
               }
            )
            .active = !this.waiting && !derivedLower;
         this.control(
               r + 13,
               260,
               190,
               28,
               "路灯 · " + (options.lights() ? "开" : "关"),
               options.lights(),
               () -> this.updateTemplateRoad(
                  new InterchangeLayout.Options(options.lanes(), options.roadClass(), options.divider(), !options.lights(), options.walk(), options.cycle())
               )
            )
            .active = !this.waiting;
         if (this.interchangeStyle.supportsSlowRoads(true)) {
            this.control(
                  r + 13,
                  297,
                  92,
                  26,
                  "人行道",
                  options.walk(),
                  () -> this.updateTemplateRoad(
                     new InterchangeLayout.Options(options.lanes(), options.roadClass(), options.divider(), options.lights(), !options.walk(), options.cycle())
                  )
               )
               .active = !this.waiting;
            this.control(
                  r + 110,
                  297,
                  93,
                  26,
                  "非机动车道",
                  options.cycle(),
                  () -> this.updateTemplateRoad(
                     new InterchangeLayout.Options(options.lanes(), options.roadClass(), options.divider(), options.lights(), options.walk(), !options.cycle())
                  )
               )
               .active = !this.waiting;
         }

         this.control(r + 13, 337, 190, 26, "‹ 返回立交", false, () -> {
            this.templateRoadPanel = false;
            this.init();
         });
      } else if (this.styleList) {
         int y = 88;

         for (InterchangeLayout.Style choice : this.interchangeChoices()) {
            this.control(r + 13, y, 190, 24, this.interchangeLabel(choice), choice == this.interchangeStyle, () -> {
               this.styleList = false;
               if (choice != this.interchangeStyle) {
                  this.interchangeStyle = choice;
                  this.loopMask = choice.defaultLoops();
               }

               this.designPreview();
            });
            y += 27;
         }

         this.control(r + 13, y + 3, 190, 24, "返回", false, () -> {
            this.styleList = false;
            this.init();
         });
      } else {
         this.ringImpact.controls(this, 15, 336);
         this.control(r + 13, 88, 190, 25, this.placeTemplate ? "B · 模板放置" : "A · 既有主路", true, () -> {
            this.invalidate();
            this.placeTemplate = !this.placeTemplate;
            if (!this.placeTemplate && this.interchangeStyle == InterchangeLayout.Style.DIAMOND) {
               this.interchangeStyle = InterchangeLayout.Style.SPUI;
            }

            this.templateRoadPanel = false;
            this.templateCenter = null;
            this.selection.clear();
            this.resetPairs();
            this.status = this.placeTemplate ? "点选模板中心 · 高架与横向道路参数可独立调整" : this.interchangeSelectionHint();
            this.init();
         }).active = !this.waiting;
         this.control(r + 13, 121, 92, 25, this.arms + " 向立交", false, () -> {
            this.arms = this.arms != 6 && (this.arms != 4 || !this.selectedSlowRoad()) ? this.arms + 1 : 3;
            this.resetPairs();
            this.interchangeStyle = this.arms == 4 && !this.placeTemplate ? InterchangeLayout.Style.SPUI : this.interchangeChoices().get(0);
            this.invalidate();
            this.init();
         });
         this.control(r + 110, 121, 93, 25, "样式列表", false, () -> {
            this.styleList = true;
            this.init();
         });
         this.control(r + 13, 154, 190, 25, this.interchangeLabel(this.interchangeStyle), false, () -> {
            List<InterchangeLayout.Style> styles = this.interchangeChoices();
            this.interchangeStyle = styles.get((styles.indexOf(this.interchangeStyle) + 1) % styles.size());
            this.loopMask = this.interchangeStyle.defaultLoops();
            this.invalidate();
            this.status = this.interchangeSelectionHint();
            this.init();
         });
         this.control(
               r + 13, 188, 92, 25, this.placeTemplate ? "旋转 " + this.templateAngle + "°" : (this.existingDiamond() ? "自动识别上下层" : "调换配对"), false, () -> {
                  if (this.placeTemplate) {
                     this.templateAngle = (this.templateAngle + 15) % 360;
                  } else {
                     int b = (this.swapArm + 1) % this.arms;
                     int previous = this.portMap[this.swapArm];
                     this.portMap[this.swapArm] = this.portMap[b];
                     this.portMap[b] = previous;
                  }

                  this.designPreview();
               }
            )
            .active = !this.existingDiamond();
         this.control(r + 110, 188, 93, 25, "镜像", this.mirrored, () -> {
            this.mirrored = !this.mirrored;
            this.designPreview();
         }).active = !this.existingDiamond();
         if (!this.placeTemplate) {
            this.control(
                  r + 13,
                  222,
                  92,
                  25,
                  this.existingDiamond() ? "沿用下层路口" : "路臂 " + (this.swapArm + 1) + " ↔ " + ((this.swapArm + 1) % this.arms + 1),
                  false,
                  () -> {
                     this.swapArm = (this.swapArm + 1) % this.arms;
                     this.init();
                  }
               )
               .active = !this.existingDiamond();
         }

         this.control(this.placeTemplate ? r + 13 : r + 110, 222, this.placeTemplate ? 190 : 93, 25, "预览", false, this::designPreview).active = !this.inspectionRequested
            && !this.waiting;
         this.control(r + 13, 256, 190, 25, "确认建造", true, () -> {
            if (this.batchToken != null) {
               this.submit();
            } else {
               this.batch("interchange", null, true);
            }
         }).active = !this.waiting && (this.inspectionClear || this.batchToken != null);
         if (!this.issues.isEmpty()) {
            this.control(r + 13, 321, 190, 24, "查看冲突 " + (this.issueIndex + 1) + " / " + this.issues.size(), false, () -> {
               this.conflictAt = this.issues.get(this.issueIndex);
               this.pivot = new Vec3(this.conflictAt.x(), this.conflictAt.y(), this.conflictAt.z());
               this.updateCamera();
               this.status = this.reasons.get(this.issueIndex);
               this.issueIndex = (this.issueIndex + 1) % this.issues.size();
               this.init();
            });
         }

         if (this.existingDiamond()) {
            EditBox range = this.field(r + 13, 378, 190, this.diamondRange, "立交范围（米）");
            range.setResponder(value -> {
               this.diamondRange = value;
               this.invalidate();
            });
         } else if (!this.placeTemplate) {
            this.control(r + 13, 378, 190, 23, "自动调整端点 · " + (this.adjustEndpoints ? "开" : "关"), this.adjustEndpoints, () -> {
               this.adjustEndpoints = !this.adjustEndpoints;
               this.designPreview();
            });
            this.control(r + 13, 405, 190, 23, "允许自动降低标高 · " + (this.allowLowering ? "开" : "关"), this.allowLowering, () -> {
               this.allowLowering = !this.allowLowering;
               this.designPreview();
            });
         } else {
            this.control(r + 13, 378, 190, 25, "主路参数 · " + InterchangeLayout.mainRoads(this.interchangeStyle).size() + " 条独立设置", false, () -> {
               this.templateRoadPanel = true;
               this.init();
            }).active = !this.waiting;
         }

         if (this.interchangeStyle.selectableLoops()) {
            List<Integer> masks = List.of(5, 10, 3, 6, 12, 9);
            List<String> ports = List.of("东南", "西南", "西北", "东北");
            ArrayList<String> labels = new ArrayList<>();

            for (int i = 0; i < ports.size(); i++) {
               if ((this.loopMask & 1 << i) != 0) {
                  labels.add(ports.get(i));
               }
            }

            this.control(r + 13, 348, 190, 24, "模板回环象限 · " + String.join("、", labels), false, () -> {
               this.loopMask = masks.get((masks.indexOf(this.loopMask) + 1) % masks.size());
               this.designPreview();
            });
         }

         if (this.interchangeStyle == InterchangeLayout.Style.DOUBLE_TRUMPET) {
            this.control(r + 13, 348, 190, 24, "连接段双向收费", this.trumpetToll, () -> {
               this.trumpetToll = !this.trumpetToll;
               this.designPreview();
            });
         }

         this.control(r + 13, 289, 190, 24, "重新选点", false, this::clearDesignPlacement).active = !this.waiting;
      }
   }

   private void clearDesignPlacement() {
      this.invalidate();
      this.selection.clear();
      this.templateCenter = null;
      this.status = this.placeTemplate ? "点选新的模板中心" : this.interchangeSelectionHint();
      this.init();
   }

   private void designPreview() {
      if (!this.waiting) {
         if (this.placeTemplate ? this.templateCenter == null : this.selection.size() < 2) {
            this.invalidate();
         } else {
            this.batch("interchange", null);
         }

         this.init();
      }
   }

   private void selectionControls() {
      CityEditor.Surface picked = this.inspected();
      boolean grouped = picked != null && picked.segment().edge().interchange() != null;
      this.control(14, 202, 48, 26, grouped ? "整组复制" : "复制", false, this::copySelection);
      this.control(67, 202, 48, 26, grouped ? "整组平移" : "平移", this.movingObjects, () -> {
         this.invalidate();
         this.movingObjects = true;
         this.layerPanel = false;
         this.taperPanel.open = false;
         this.propertiesClosed = false;
         this.init();
      }).active = !this.selection.isEmpty();
      this.control(120, 202, 49, 26, grouped ? "整组拆除" : "拆除", false, () -> this.batch("delete", null));
      boolean rampPiece = this.selection.size() == 1
         && picked != null
         && picked.segment().edge().interchange() != null
         && picked.segment().edge().profile().roadClass() == CrossSection.RoadClass.RAMP;
      this.control(14, 235, 74, 26, rampPiece ? "拆此转向" : "中点分割", false, () -> this.batch(rampPiece ? "deleteTurn" : "split", null));
      boolean lockedSection = this.lockedRampSectionSelection();
      EditorStyle.Control applySection = this.control(95, 235, 74, 26, lockedSection ? "断面固定" : "应用断面", false, () -> this.batch("profile", null));
      applySection.active = !lockedSection;
      if (lockedSection) {
         applySection.setTooltip(Tooltip.create(Component.literal("该匝道的汇出或汇入方式固定使用单车道无应急带断面")));
      }

      boolean railway = this.selection.size() == 1 && picked != null && !picked.segment().edge().rail().sources().isEmpty();
      if (railway) {
         this.railStructureControls(picked.segment().edge(), 14, 269, 155);
      }

      int sectionY = railway ? 335 : 269;
      this.control(14, sectionY, 155, 26, "保存所选横截面", false, this::saveSelectedSection).active = this.selection.size() == 1;
      this.control(14, sectionY + 34, 155, 24, "多层选择", this.layerPanel, () -> {
         this.layerPanel = !this.layerPanel;
         this.taperPanel.open = false;
         this.movingObjects = false;
         this.propertiesClosed = false;
         if (this.lowerText == null) {
            CityEditor.Surface s = this.inspected();
            this.lowerText = String.valueOf(s == null ? this.mc.level.getMinBuildHeight() : s.minRoadY);
            this.upperText = String.valueOf(s == null ? this.mc.level.getMaxBuildHeight() : s.maxRoadY);
         }

         this.init();
      });
      this.control(14, sectionY + 67, 75, 25, "逐车道合流", this.taperPanel.open, this::openTaper).active = this.singleRoad() && !railway;
      this.control(94, sectionY + 67, 75, 25, this.containsRail() ? "铁路属性" : "道路属性", this.speedPanel, this::openRoadProperties).active = this.mode.equals("框选")
         && !this.selection.isEmpty();
      if (picked != null && picked.segment().edge().freeRamp() != null) {
         this.control(14, sectionY + 100, 155, 25, "编辑匝道", false, () -> this.freeRamp.open(picked.segment().edge().freeRamp())).active = !this.waiting;
      } else if (picked != null && picked.segment().edge().interchange() != null) {
         this.control(14, sectionY + 100, 155, 25, "更新出口牌", false, () -> this.batch("interchangeSigns", null)).active = !this.selection.isEmpty();
      }

      if (this.canReverseTraffic()) {
         this.control(
               14,
               sectionY + (picked != null && picked.segment().edge().freeRamp() != null ? 131 : 100),
               155,
               25,
               "改变行驶方向",
               false,
               () -> this.batch("reverseTraffic", null)
            )
            .active = !this.waiting;
      }
   }

   private void layerControls(int r) {
      EditBox lower = this.field(r + 13, 108, 90, this.lowerText, "最低高度");
      EditBox upper = this.field(r + 111, 108, 92, this.upperText, "最高高度");
      lower.setResponder(v -> this.lowerText = v);
      upper.setResponder(v -> this.upperText = v);
      this.control(r + 13, 146, 190, 27, "锁定高度范围", this.layerLocked, () -> {
         try {
            this.lockLayer(Double.parseDouble(this.lowerText), Double.parseDouble(this.upperText));
         } catch (IllegalArgumentException var2x) {
            this.status = "请填写有限的高度值，最低高度不能高于最高高度";
         }

         this.init();
      });
      this.control(r + 13, 182, 190, 27, "锁定选中层", false, () -> {
         CityEditor.Surface s = this.inspected();
         if (s != null) {
            this.lowerText = String.valueOf(s.minRoadY);
            this.upperText = String.valueOf(s.maxRoadY);
            this.lockLayer(s.minRoadY, s.maxRoadY);
            this.init();
         }
      }).active = this.selection.size() == 1;
      this.control(r + 13, 225, 92, 26, "隐藏其他层", this.hideOtherLayers, () -> {
         this.hideOtherLayers = !this.hideOtherLayers;
         this.init();
      }).active = this.layerLocked;
      this.control(r + 111, 225, 92, 26, "半透明透视", this.xray, () -> {
         this.xray = !this.xray;
         this.previousHits = List.of();
         this.init();
      });
      this.control(r + 13, 268, 190, 27, "解除锁层", false, () -> {
         this.layerLocked = false;
         this.hideOtherLayers = false;
         this.previousHits = List.of();
         this.status = "可以选择所有高度的道路";
         this.init();
      }).active = this.layerLocked;
      this.control(r + 111, 298, 92, 24, "退出多层选择", false, this::closeLayerSettings);
   }

   private void closeLayerSettings() {
      this.layerPanel = false;
      this.init();
   }

   private void lockLayer(double lower, double upper) {
      if (Double.isFinite(lower) && Double.isFinite(upper) && !(lower > upper)) {
         this.layerMin = lower;
         this.layerMax = upper;
         this.layerLocked = true;
         this.previousHits = List.of();
         if (this.selection.keySet().removeIf(id -> !this.eligible(id)) && this.batchToken != null) {
            this.invalidate();
         }

         this.status = "已锁定 " + lower + " 至 " + upper + " m · 相交路段整段可选";
      } else {
         throw new IllegalArgumentException();
      }
   }

   private void railControls(int r) {
      this.control(r + 13, 105, 94, 24, "添加邻轨", false, () -> {
         this.railStart = null;
         this.railEnd = null;
         this.end = null;
         this.invalidate();
         this.status = "点选下一股铁轨";
         this.init();
      }).active = this.railPairs.size() < 8 && !this.railPairs.isEmpty();
      this.control(r + 111, 105, 92, 24, "移除末股", false, () -> {
         this.railPairs.remove(this.railPairs.size() - 1);
         if (this.railPairs.isEmpty()) {
            this.reset();
         } else {
            RailSelection.Pair pair = this.railPairs.get(this.railPairs.size() - 1);
            this.railStart = pair.from();
            this.railEnd = pair.to();
            this.start = trackPoint(this.railStart);
            this.end = trackPoint(this.railEnd);
            this.prepare();
         }

         this.init();
      }).active = !this.railPairs.isEmpty();
      this.control(r + 13, 163, 90, 24, "左侧护栏", this.leftFence, () -> {
         this.leftFence = !this.leftFence;
         this.refreshRail();
      });
      this.control(r + 110, 163, 92, 24, "右侧护栏", this.rightFence, () -> {
         this.rightFence = !this.rightFence;
         this.refreshRail();
      });
      this.control(r + 13, 195, 90, 24, "混凝土护栏", !this.meshFence, () -> {
         this.meshFence = false;
         this.refreshRail();
      });
      this.control(r + 110, 195, 92, 24, "护栏网", this.meshFence, () -> {
         this.meshFence = true;
         this.refreshRail();
      });
      this.control(r + 13, 235, 90, 26, "接触网", this.wire, () -> {
         this.wire = !this.wire;
         this.refreshRail();
      });
      this.control(r + 110, 235, 92, 26, this.railDetails ? "收起参数" : "路基参数", this.railDetails, () -> {
         this.railDetails = !this.railDetails;
         this.init();
      });
      if (this.railDetails) {
         EditBox wide = this.field(r + 13, 289, 89, this.bedWidth, "路基宽度");
         EditBox gap = this.field(r + 111, 289, 90, this.railClearance, "铁路净空");
         EditBox spacing = this.field(r + 13, 336, 89, this.poleSpacing, "立柱间距");
         EditBox cable = this.field(r + 111, 336, 90, this.wireHeight, "导线高度");

         for (EditBox box : List.of(wide, gap, spacing, cable)) {
            box.setMaxLength(10);
         }

         wide.setResponder(v -> {
            this.bedWidth = v;
            this.invalidate();
         });
         gap.setResponder(v -> {
            this.railClearance = v;
            this.invalidate();
         });
         spacing.setResponder(v -> {
            this.poleSpacing = v;
            this.invalidate();
         });
         cable.setResponder(v -> {
            this.wireHeight = v;
            this.invalidate();
         });
         this.control(r + 13, 366, 92, 24, this.poleLeft ? "单轨杆 · 左" : "单轨杆 · 右", false, () -> {
            this.poleLeft = !this.poleLeft;
            this.refreshRail();
         });
         this.control(r + 111, 366, 90, 24, "更新预览", false, this::refreshRail);
      }

      if (!this.railDetails) {
         List<RoadGraph.Structure> modes = List.of(
            RoadGraph.Structure.AUTO,
            RoadGraph.Structure.GROUND,
            RoadGraph.Structure.ELEVATED,
            RoadGraph.Structure.EXCAVATION,
            RoadGraph.Structure.OPEN_CUT,
            RoadGraph.Structure.TUNNEL,
            RoadGraph.Structure.ROUND_TUNNEL
         );
         this.control(r + 13, 268, 92, 24, "结构 · " + (this.railEmbankment ? "地面" : this.railStructure.label), false, () -> {
            this.railStructure = modes.get((modes.indexOf(this.railStructure) + 1) % modes.size());
            this.refreshRail();
         }).active = !this.railEmbankment;
         this.control(r + 110, 268, 92, 24, this.railEmbankment ? "梯形路堤" : "标准路基", this.railEmbankment, () -> {
            this.railEmbankment = !this.railEmbankment;
            this.refreshRail();
         }).active = this.railStructure == RoadGraph.Structure.GROUND || this.railStructure == RoadGraph.Structure.AUTO;
      }

      int y = this.railDetails ? 410 : 302;
      this.control(r + 13, y, 90, 27, "建造", true, this::submit).active = this.token != null && !this.waiting;
      this.control(r + 110, y, 92, 27, "取消", false, () -> {
         this.reset();
         this.init();
      });
   }

   private String snapLabel(RoadSnapping.Mode option) {
      return option == RoadSnapping.Mode.ANGLE ? "角度 15°" : option.label;
   }

   private String snapSummary() {
      ArrayList<String> labels = new ArrayList<>();

      for (RoadSnapping.Mode option : this.snaps) {
         if (option != RoadSnapping.Mode.GRID) {
            labels.add(this.snapLabel(option));
         }
      }

      if (this.heightSnap) {
         labels.add("高度");
      }

      return labels.isEmpty() ? "吸附已关闭" : String.join(" / ", labels);
   }

   private String snapExplanation(RoadSnapping.Mode option) {
      return switch (option) {
         case NODE -> "落点吸附到已有道路端点，并建立连接。";
         case EDGE -> "落点吸附到道路左右边缘。";
         case LANE -> "落点吸附到机动车道中心。";
         case TANGENT -> "从已有道路接出时，让曲线方向与接点处道路方向连续。";
         case GRADE -> "从已有道路接出时，沿用接点的纵坡；高度吸附开启时以固定 Y 为准。";
         case ANGLE -> "从起点出发的方向以世界坐标每 15° 对齐；不锁高度。";
         case PARALLEL -> "先选择参考道路。填写距离：复制整条连续道路的平面线型，可换侧和调高；留空：起点确定间距，端点可调整长度，两端保持平行。距离按两条道路中心线计算。";
         case GRID -> "高度吸附取代网格吸附。";
      };
   }

   private void helpControls() {
      int width = Math.min(620, this.canvasWidth() - 30);
      int left = (this.canvasWidth() - width) / 2;
      this.control(left + width - 91, 419, 75, 25, "返回编辑", true, () -> {
         this.helpPanel = false;
         this.init();
      });
      String[] titles = new String[]{"键鼠操作", "接头方式", "高度与预览", "绘制吸附"};

      for (int i = 0; i < titles.length; i++) {
         int page = i;
         this.control(left + 15 + i * (width - 30) / 4, 89, (width - 30) / 4 - 5, 25, titles[i], this.helpPage == i, () -> {
            this.helpPage = page;
            this.init();
         });
      }
   }

   private void drawHelp(GuiGraphics g) {
      int width = Math.min(620, this.canvasWidth() - 30);
      int left = (this.canvasWidth() - width) / 2;
      g.fill(0, 0, this.canvasWidth(), 506, -1723771559);
      panel(g, left, 48, width, 406);
      label(g, "道路编辑操作说明", left + 15, 63, 1.6F);

      String[] rows = switch (this.helpPage) {
         case 0 -> new String[]{
            "普通道路和匝道共用相机：WASD 平移；中键拖动旋转；滚轮缩放；Ctrl+滚轮调相机移速。",
            "空格上升，Shift 下降；T 切俯视，F 聚焦当前道路。",
            "左键点击落点；左键拖动端点或途径点平移；按住 Ctrl 再左键拖动，只改变高度。",
            "匝道：选择 A 起点，点击空地添加途径点，点击目标道路、双击终点或 Enter 结束布线。",
            "完成布线后可拖点微调；曲线中的 ＋ 可插入途径点，Delete 删除选中点。",
            "右键单击撤回上一落点；Ctrl+Z / Ctrl+Y 撤销或重做草稿编辑，一次拖动记为一步。",
            "橙色方块是 A/B 接头，青色方块是途径点。连接主路的接头沿主路滑动，标高跟随主路。",
            "点击确认建造提交；选中已建匝道可‘编辑匝道’，选中单向路可‘改变行驶方向’，预览后建造。"
         };
         case 1 -> new String[]{
            "A 起点、B 终点表示绘制顺序。实际行驶方向由‘A → B / B → A’单独决定。",
            "车道渐变：沿主路行驶方向分流或汇流，通过渐变段连接匝道。",
            "增道：在主路旁增加辅助车道，连接前后主路原有车道数保持不变。",
            "借道：使用主路车道分出或并入。反向汇入单向主路时，可选双黄线、中央分隔带、护栏或绿化带。",
            "匝道 Y 型分合流：连接另一条匝道，形成共同路面后再分开或汇合。",
            "地面平交：形成同一标高的普通道路路口；车辆需要转弯通过路口。",
            "自由端点：独立落在空间中，不会仅因靠近道路而自动连接。",
            "节点续接：在 A/B 端选‘节点续接’，再点道路末端的目标车道；按该车道组接入，已占用端口不可续接。"
         };
         case 2 -> new String[]{
            "渐变长度：主路与匝道分合流的横向过渡长度。鼻端是两幅路面实际分开的位置。",
            "鼻端保护：鼻端外额外保持主路标高与纵坡的距离，保护区结束后才开始改变纵坡。",
            "自动高度：系统根据两端与经过点连续调整纵坡，并尝试满足道路净空。",
            "锁定 Y：此途径点使用输入的世界高度。相对基准：输入值是相对两端基准线的高度差。",
            "曲线张力：控制途径点附近曲线弯曲范围；1.00 为默认值，修改不会改变该点的落点。",
            "净空：上下道路之间所需的可通行高度。结构可指定地面、高架或隧道，自动模式按现场选择。",
            "拖动立即显示曲线；松手后分步校验接头、地形和净空，完成后更新完整预览。校验中按 Enter 会在通过后建造。",
            "坡度和转弯建议是提醒；红色标记用于定位真正的路面重叠或净空冲突。"
         };
         default -> new String[]{
            "高度：先点参考道路上的一点读取 Y，或直接输入世界 Y。开启后所有绘制点都固定在该高度。",
            "平行：先选择参考道路，默认使用同一条连续道路的全部线型。距离按两条中心线在水平投影中的距离计算。",
            "填写平行距离：按参考道路生成直线、曲线或圆弧。只可切换参考道路的左右侧，以及 Ctrl+拖动调高。",
            "平行距离留空：起点确定间距，拖动任一端点会同步调整另一端。",
            "角度吸附：从起点出发的方向以世界坐标每 15° 对齐；有助于画斜向直线，不改变高度。",
            "坡度吸附：从已有道路接出时沿用接点纵坡；它需要道路接点作为参考。高度吸附的固定 Y 优先。",
            "切线吸附：曲线接出时对齐原道路方向。节点、边缘、车道分别对应端点、路缘位置、车道中心。",
            "吸附面板打开时，面板外仍可中键旋转、滚轮缩放；输入框和按钮内不会触发相机。"
         };
      };
      int y = 128;

      for (String row : rows) {
         for (FormattedCharSequence line : EditorStyle.font().split(Component.literal(row), width - 34)) {
            g.drawString(EditorStyle.font(), line, left + 17, y, -1510925, false);
            y += 12;
         }

         y += 9;
      }
   }

   private void snapControls() {
      int r = this.right();
      int i = 0;

      for (RoadSnapping.Mode option : RoadSnapping.Mode.values()) {
         if (option != RoadSnapping.Mode.GRID) {
            int n = i++;
            EditorStyle.Control button = this.control(
               r + 13 + n % 2 * 97, 98 + n / 2 * 36, 91, 27, this.snapLabel(option), this.snaps.contains(option), () -> {
                  if (option == RoadSnapping.Mode.PARALLEL) {
                     if (this.snaps.remove(option)) {
                        this.parallelPlacement = false;
                        this.parallelReference = List.of();
                        this.parallelRoad = null;
                        this.parallelCurves = List.of();
                        this.reset();
                     } else {
                        try {
                           this.readParallelDistance();
                           this.snaps.add(option);
                           this.pickingParallel = true;
                           this.pickingHeight = false;
                           this.snapPanel = false;
                           this.status = "点击一条道路作为平行参考（整条连续道路）";
                        } catch (IllegalArgumentException var3) {
                           this.status = var3.getMessage();
                        }
                     }
                  } else if (!this.snaps.remove(option)) {
                     this.snaps.add(option);
                  }

                  this.init();
               }
            );
            button.setTooltip(Tooltip.create(Component.literal(this.snapExplanation(option))));
         }
      }

      this.control(r + 110, 206, 91, 27, "高度", this.heightSnap, () -> {
         this.heightSnap = !this.heightSnap;
         if (this.heightSnap) {
            this.pickingHeight = true;
            this.pickingParallel = false;
            this.snapPanel = false;
            this.status = "点击参考道路的一点读取 Y，或在吸附设置中直接填写高度";
         } else {
            this.levelLocked = this.levelFromFirst = false;
            this.fixedY = null;
            this.heightInput = null;
            this.pickingHeight = false;
            this.status = "高度吸附已关闭";
         }

         this.init();
      }).setTooltip(Tooltip.create(Component.literal("选择道路某一点读取世界 Y；也可直接填写。开启后新建道路所有点使用该高度。")));
      this.control(r + 13, 241, 188, 23, this.oneSideContact ? "新建丁字口 · 单边" : "新建丁字口 · 全向", this.oneSideContact, () -> {
         this.oneSideContact = !this.oneSideContact;
         this.invalidate();
         this.init();
      });
      EditBox height = this.field(r + 13, 292, 90, this.snapHeightInput, "高度 Y（米）");
      height.setResponder(v -> this.snapHeightInput = v);
      EditBox distance = this.field(r + 110, 292, 90, this.parallelDistanceInput, "平行距离（米，可留空）");
      distance.setResponder(v -> this.parallelDistanceInput = v);
      this.control(r + 13, 320, 90, 22, "点选高度", false, () -> {
         this.heightSnap = true;
         this.pickingHeight = true;
         this.pickingParallel = false;
         this.snapPanel = false;
         this.status = "点击参考道路的一点读取高度";
         this.init();
      });
      this.control(r + 110, 320, 90, 22, "重选参考", false, () -> {
         try {
            this.readParallelDistance();
            this.snaps.add(RoadSnapping.Mode.PARALLEL);
            this.pickingParallel = true;
            this.pickingHeight = false;
            this.snapPanel = false;
            this.status = "点击平行参考道路";
            this.init();
         } catch (IllegalArgumentException var2x) {
            this.status = var2x.getMessage();
         }
      });
      this.control(r + 13, 352, 188, 27, "应用吸附规则", true, () -> {
         try {
            this.readParallelDistance();
            if (this.heightSnap) {
               if (this.snapHeightInput.isBlank()) {
                  this.pickingHeight = true;
                  this.snapPanel = false;
                  this.status = "点击参考道路取高度，或返回设置填写 Y";
                  this.init();
                  return;
               }

               double y = Double.parseDouble(this.snapHeightInput);
               if (!Double.isFinite(y) || y < this.mc.level.getMinBuildHeight() || y >= this.mc.level.getMaxBuildHeight()) {
                  throw new IllegalArgumentException("高度 Y 超出世界范围");
               }

               this.pickingHeight = false;
               this.applyHeight(y);
            }

            this.snapPanel = false;
            this.snapHover = null;
            if (this.snaps.contains(RoadSnapping.Mode.PARALLEL) && this.parallelReference.isEmpty()) {
               this.pickingParallel = true;
               this.status = "点击平行参考道路";
            } else if (this.lockedParallel()) {
               this.pickingParallel = false;
               this.parallelY = this.fixedY == null ? this.parallelY : this.fixedY;
               this.updateParallel(null);
               this.prepare();
            } else if (this.autoParallel()) {
               this.configureParallelRange();
               if (this.end != null) {
                  this.prepare();
               }
            } else if (this.end != null) {
               this.rebuild(this.end);
               this.prepare();
            }

            this.init();
         } catch (IllegalArgumentException var3) {
            this.status = var3 instanceof NumberFormatException ? "请输入有效高度；平行距离可留空" : var3.getMessage();
         }
      });
   }

   private void readParallelDistance() {
      Double next = this.parallelDistanceInput.isBlank() ? null : Double.valueOf(this.parallelDistanceInput);
      if (next == null || Double.isFinite(next) && !(next < 0.0)) {
         if (!Objects.equals(next, this.parallelDistance)) {
            this.parallelRange = null;
            this.parallelSources = List.of();
         }

         this.parallelDistance = next;
      } else {
         throw new IllegalArgumentException("平行距离应为非负数；留空时用起点确定距离");
      }
   }

   private boolean lockedParallel() {
      return this.mode.equals("绘制")
         && !this.rampTool
         && !this.railMode
         && this.snaps.contains(RoadSnapping.Mode.PARALLEL)
         && this.parallelDistance != null
         && !this.parallelReference.isEmpty();
   }

   private boolean autoParallel() {
      return this.mode.equals("绘制")
         && !this.rampTool
         && !this.railMode
         && this.snaps.contains(RoadSnapping.Mode.PARALLEL)
         && this.parallelDistance == null
         && !this.parallelReference.isEmpty();
   }

   private boolean constrainedParallel() {
      return this.lockedParallel() || this.autoParallel();
   }

   private void configureParallelRange() {
      this.parallelSources = ParallelRoadGeometry.sources(this.parallelReference);
      this.parallelRange = null;
      this.parallelCurves = List.of();
      this.freeDrawing = false;
      this.curved = this.circular = false;
      this.bend = null;
      this.throughPoints.clear();
      this.snapStart = this.snapEnd = null;
      this.startId = null;
      this.parallelRange = ParallelRoadGeometry.resume(this.parallelSources, this.start, this.end, this.heightSnap ? this.fixedY : null);
      if (this.parallelRange != null) {
         this.showParallelRange(this.end != null);
      }

      this.status = "平行约束已开启 · 点选起终点；拖动任一端点会同步调整另一端的横向距离";
   }

   private ParallelRoadGeometry.Range activeParallelRange() {
      if (this.parallelSources.isEmpty()) {
         this.parallelSources = ParallelRoadGeometry.sources(this.parallelReference);
      }

      if (this.parallelRange == null) {
         this.parallelRange = ParallelRoadGeometry.resume(this.parallelSources, this.start, this.end, this.heightSnap ? this.fixedY : null);
      }

      return this.parallelRange;
   }

   private void showParallelRange(boolean completed) {
      if (this.parallelRange != null) {
         this.parallelY = this.parallelRange.y();
         this.start = ParallelRoadGeometry.point(this.parallelSources, this.parallelRange.from(), this.parallelRange.lateral(), this.parallelY);
         if (Math.abs(this.parallelRange.from() - this.parallelRange.to()) < 1.0E-9) {
            this.parallelCurves = List.of();
            this.draft = null;
            if (completed) {
               this.end = this.start;
            }
         } else {
            this.parallelCurves = ParallelRoadGeometry.curves(this.parallelSources, this.parallelRange);
            Point3 last = this.parallelCurves.get(this.parallelCurves.size() - 1).end();
            if (completed) {
               this.end = last;
            } else {
               this.hover = last;
            }

            this.snapStart = this.snapEnd = this.snapHover = null;
            this.startId = null;
            this.freeDrawing = false;
            this.bend = null;
            this.throughPoints.clear();
            if (this.drawingProfile == null) {
               this.drawingProfile = this.profile;
            }

            this.draft = CircularRoute.ribbon(this.parallelCurves);
         }
      }
   }

   private boolean pickDrawingReference(double x, double y) {
      if (!this.pickingHeight && !this.pickingParallel) {
         return false;
      } else {
         Camera cam = this.mc.gameRenderer.getMainCamera();
         Vec3 origin = cam.getPosition();
         Vec3 ray = cam.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
         BlockHitResult obstacle = this.mc.level.clip(new ClipContext(origin, origin.add(ray.scale(510.0)), Block.COLLIDER, Fluid.NONE, this.camera));
         double reach = obstacle.getType() == Type.BLOCK ? origin.distanceTo(obstacle.getLocation()) + 0.05 : 510.0;
         List<ContinuousCollision.RoadHit> hits = ContinuousCollision.roadHits(this.mc.level, origin, ray, reach, this::eligible);
         if (hits.isEmpty()) {
            this.status = "请点击可见道路的路面";
            return true;
         } else {
            ContinuousCollision.RoadHit hit = hits.get(0);
            CityEditor.Surface surface = CityEditor.surface(hit.id());
            if (surface == null) {
               return true;
            } else {
               Vec3 at = origin.add(ray.scale(hit.distance()));
               Point3 point = new Point3(at.x, at.y, at.z);
               if (this.pickingHeight) {
                  this.pickingHeight = false;
                  this.heightSnap = true;
                  this.snapHeightInput = Double.toString(point.y());
                  this.applyHeight(point.y());
                  if (this.lockedParallel()) {
                     this.parallelY = point.y();
                     this.updateParallel(null);
                     this.prepare();
                  }

                  this.status = "高度吸附：所有绘制点 Y = " + String.format(Locale.ROOT, "%.2f", point.y());
                  this.init();
                  return true;
               } else {
                  try {
                     this.pickingParallel = false;
                     this.parallelRoad = hit.id();
                     this.parallelVersions.clear();
                     this.parallelReference = ParallelRoadGeometry.alignment(
                        CityEditor.surfaces().stream().map(CityEditor.Surface::segment).toList(), this.parallelRoad
                     );

                     for (RoadGraph.Segment road : this.parallelReference) {
                        CityEditor.Surface current = CityEditor.surface(road.edge().id());
                        this.parallelVersions.put(road.edge().id(), current.version());
                     }

                     this.parallelY = this.fixedY == null ? point.y() : this.fixedY;
                     if (this.lockedParallel()) {
                        this.parallelPlacement = true;
                        this.updateParallel(point);
                        this.status = "移动鼠标选择左右侧，左键放置；Ctrl+左键拖动调高";
                     } else {
                        this.configureParallelRange();
                        this.invalidate();
                        this.showParallelRange(this.end != null);
                        if (this.end != null) {
                           this.prepare();
                        }
                     }

                     this.init();
                  } catch (IllegalArgumentException var19) {
                     this.status = var19.getMessage();
                  }

                  return true;
               }
            }
         }
      }
   }

   private void updateParallel(Point3 pointer) {
      if (this.lockedParallel()) {
         try {
            if (pointer != null) {
               this.parallelSide = ParallelRoadGeometry.side(this.parallelReference, pointer);
            }

            double y = this.heightSnap && this.fixedY != null ? this.fixedY : this.parallelY;
            if (!this.parallelCurves.isEmpty()
               && this.computedParallelReference == this.parallelReference
               && this.computedParallelSide == this.parallelSide
               && this.computedParallelDistance == this.parallelDistance
               && this.parallelCurves.get(0).start().y() == y) {
               return;
            }

            this.parallelCurves = ParallelRoadGeometry.curves(this.parallelReference, this.parallelDistance, this.parallelSide, y);
            this.computedParallelDistance = this.parallelDistance;
            this.computedParallelSide = this.parallelSide;
            this.computedParallelReference = this.parallelReference;
            this.start = this.parallelCurves.get(0).start();
            this.end = this.parallelCurves.get(this.parallelCurves.size() - 1).end();
            this.bend = null;
            this.throughPoints.clear();
            this.snapStart = this.snapEnd = null;
            this.startId = null;
            this.freeDrawing = false;
            this.curved = this.parallelCurves
               .stream()
               .anyMatch(
                  c -> c.out().distance(c.start().mix(c.end(), 0.3333333333333333)) > 1.0E-6
                     || c.in().distance(c.start().mix(c.end(), 0.6666666666666666)) > 1.0E-6
               );
            this.circular = false;
            if (this.drawingProfile == null) {
               this.drawingProfile = this.profile;
            }

            this.invalidate();
            this.draft = CircularRoute.ribbon(this.parallelCurves);
         } catch (IllegalArgumentException var4) {
            this.status = var4.getMessage();
         }
      }
   }

   // Numeric edits normally clear all pick references. Recover a straight
   // access only for an exact, enabled snap pair. Never move a typed point
   // onto a different lane, round a near miss or turn a free curve into a link.
   private void exactAccessContacts() {
      if (!this.mode.equals("绘制") || this.railMode || this.rampTool || this.curved || this.circular
         || this.freeDrawing || this.constrainedParallel() || this.structure != RoadGraph.Structure.AUTO
         || !this.snaps.contains(RoadSnapping.Mode.NODE) || !this.snaps.contains(RoadSnapping.Mode.TANGENT)
         || Math.abs(this.start.y()-this.end.y()) < 0.5) return;
      final double eps = 1.0E-6;
      RoadSnapping.Hit a = ContinuousCollision.snap(this.mc.level, this.start, this.snaps, eps, this::eligible);
      RoadSnapping.Hit b = ContinuousCollision.snap(this.mc.level, this.end, this.snaps, eps, this::eligible);
      if (a == null || b == null || a.point().distance(this.start)>eps || b.point().distance(this.end)>eps) return;
      DrawnAccessDraft.Contact from = this.accessContact(a), to = this.accessContact(b);
      if (!DrawnAccessDraft.workCut(from) && !DrawnAccessDraft.workCut(to)) return;
      DrawnAccessDraft.Match m;
      try {
         m = DrawnAccessDraft.match(this.draftProfile(), List.of(RoadCurve.line(a.point(), b.point())), from, to, this.accessGroundFlow);
      } catch (IllegalArgumentException notAnAccess) {
         return;
      }
      if (m == null || m.landing().distance(m.targetAtStart() ? this.end : this.start)>eps) return;
      this.start = a.point();
      this.end = b.point();
      this.snapStart = a;
      this.snapEnd = b;
      this.startId = m.targetAtStart() ? a.node() : null;
   }

   private void preciseControls() {
      int r = this.right();
      this.exactStart = this.field(r + 13, 115, 190, JobPanel.coordinates(this.jobStart()), "起点 X Y Z");
      this.exactEnd = this.field(r + 13, 181, 190, JobPanel.coordinates(this.jobEnd()), "终点 X Y Z");
      if (this.curved) {
         this.exactBend = this.field(r + 13, 247, 190, "", this.circular ? "圆弧经过点 X Y Z" : "经过点 X Y Z");
         this.exactBend.setMaxLength(this.circular ? 100 : 32767);
         this.exactBend
            .setValue(
               this.circular
                  ? (this.bend == null ? "" : JobPanel.coordinates(this.bend))
                  : String.join("; ", this.throughPoints.stream().map(JobPanel::coordinates).toList())
            );
      }

      this.control(r + 13, 306, 90, 27, "预览", true, () -> {
         try {
            Point3 a = JobPanel.point(this.exactStart.getValue());
            Point3 b = JobPanel.point(this.exactEnd.getValue());
            if (this.cardinalDraft()) {
               b = RoadSnapping.cardinal(b, a);
            }

            Point3 c = this.circular && !this.exactBend.getValue().isBlank() ? JobPanel.point(this.exactBend.getValue()) : null;
            ArrayList<Point3> via = new ArrayList<>();
            if (this.curved && !this.circular && !this.exactBend.getValue().isBlank()) {
               for (String point : this.exactBend.getValue().split("[;；]", -1)) {
                  via.add(JobPanel.point(point.strip()));
               }

               ThroughRoute.curves(a, via, b);
            }

            if (this.circular && c == null) {
               throw new IllegalArgumentException("请输入圆弧经过点");
            }

            if (a.distance(b) < 1.0E-7) {
               throw new IllegalArgumentException("起点与终点重合");
            }

            if (this.levelLocked) {
               double y = a.y();
               b = atY(b, y);
               c = atY(c, y);
               via.replaceAll(pointx -> atY(pointx, y));
               this.fixedY = y;
               this.heightInput = Double.toString(y);
            } else if (this.heightSnap && this.fixedY != null) {
               a = atY(a, this.fixedY);
               b = atY(b, this.fixedY);
               c = atY(c, this.fixedY);
               double y = this.fixedY;
               via.replaceAll(pointx -> atY(pointx, y));
            } else if (!this.rampTool) {
               this.levelFromFirst = false;
               this.fixedY = null;
               this.heightInput = null;
            }

            if (!a.equals(this.start)) {
               this.startId = null;
            }

            this.freeDrawing = this.curved && !this.circular;
            this.throughPoints.clear();
            this.throughPoints.addAll(via);
            this.start = a;
            this.end = b;
            this.bend = c;
            this.snapStart = null;
            this.snapEnd = null;
            if (this.drawingProfile == null) {
               this.drawingProfile = this.profile;
            }

            this.precise = false;
            this.exactAccessContacts();
            this.rebuild(this.end);
            this.prepare();
            this.init();
         } catch (IllegalArgumentException var9) {
            this.status = var9 instanceof NumberFormatException ? "坐标须为数字" : var9.getMessage();
         }
      });
      this.control(r + 111, 306, 92, 27, "返回", false, () -> {
         this.precise = false;
         this.init();
      });
   }

   private void refreshRail() {
      this.invalidate();
      if (this.end != null) {
         this.prepare();
      }

      this.init();
   }

   private static Point3 trackPoint(BlockPos p) {
      return new Point3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
   }

   private String bandName(CrossSection.Band band) {
      CrossSection.Kind k = band.kind();
      if (k == CrossSection.Kind.SHOULDER) {
         if (band.width() <= 0.55) {
            return "路缘带";
         } else {
            return band.width() >= 3.0 ? "应急车道" : "路肩";
         }
      } else {
         for (StandardSections.Component item : components) {
            if (item.kind == k) {
               return item.label;
            }
         }

         return "铁路路基";
      }
   }

   private void changedBands(List<CrossSection.Band> bands) {
      this.profile = new CrossSection(
         "custom",
         this.profile.version() + 1,
         bands,
         this.profile.dashedCenter(),
         this.profile.markings(),
         this.profile.roadClass(),
         this.profile.medianConversion(),
         this.profile.lighting(),
         this.profile.bridge(),
         this.profile.speedLimit(),
         this.profile.roadName()
      );
      this.bandIndex = Mth.clamp(this.bandIndex, 0, bands.size() - 1);
      this.propertyMessage = "";
      this.init();
   }

   private void addBandAt(int index) {
      ArrayList<CrossSection.Band> bands = new ArrayList<>(this.profile.bands());
      this.bandIndex = index;
      bands.add(index, components[this.addComponent].create(UUID.randomUUID().toString(), this.profile.roadClass()));
      this.changedBands(bands);
   }

   private int dropAt(double x) {
      double cursor = 217.0;
      double space = this.canvasWidth() - 439;
      List<CrossSection.Band> bands = this.profile.bands();

      for (int i = 0; i < bands.size(); i++) {
         double width = bands.get(i).width() * space / this.profile.width();
         if (x < cursor + width / 2.0) {
            return i;
         }

         cursor += width;
      }

      return bands.size();
   }

   private void drawBandDrag(GuiGraphics g) {
      if (this.bandDragging && this.mode.equals("横截面")) {
         if (this.paletteDrag >= 0 || this.dragBand >= 0 && this.dragBand < this.profile.bands().size()) {
            double x = this.bandPointerX / this.scale();
            double y = this.bandPointerY / this.scale();
            int left = 217;
            int right = this.canvasWidth() - 222;
            if (x >= left && x <= right && y >= 153.0 && y <= 296.0) {
               int slot = this.dropAt(x);
               double position = left;

               for (int i = 0; i < slot; i++) {
                  position += this.profile.bands().get(i).width() * (right - left) / this.profile.width();
               }

               long now = Util.getMillis();
               double f = 1.0 - Math.exp(-Math.max(0L, now - this.dragStartTime) / 45.0);
               this.dropMarker = Double.isFinite(this.dropMarker) ? this.dropMarker + (position - this.dropMarker) * f : position;
               this.dragStartTime = now;
               int p = (int)Math.round(this.dropMarker);
               g.fill(p - 2, 159, p + 2, 289, -10104595);
               g.fill(p - 7, 159, p + 7, 163, -10104595);
            }

            String name = this.paletteDrag < 0 ? this.bandName(this.profile.bands().get(this.dragBand)) : components[this.paletteDrag].label;
            int px = (int)x + 8;
            int py = (int)y - 17;
            EditorStyle.box(g, px, py, 83, 23, -182966225, -10104595);
            label(g, name, px + 6, py + 5, 1.2F);
         }
      }
   }

   private void changeFurniture(boolean cyclePlant, boolean toggleTactile, boolean cycleFinish) {
      if (this.applyBand()) {
         ArrayList<CrossSection.Band> bands = new ArrayList<>(this.profile.bands());
         CrossSection.Band b = bands.get(this.bandIndex);
         CrossSection.Planting[] types = CrossSection.Planting.values();
         CrossSection.Planting plant = cyclePlant ? types[(b.planting().ordinal() + 1) % types.length] : b.planting();
         String material = b.material();
         int finish = WALK_FINISHES.indexOf(material.replace("minecraft:", ""));
         if (cycleFinish) {
            material = "minecraft:" + WALK_FINISHES.get((finish + 1) % WALK_FINISHES.size());
         }

         try {
            bands.set(
               this.bandIndex,
               new CrossSection.Band(
                  b.id(), b.kind(), b.direction(), b.width(), b.height(), material, plant, b.spacing(), toggleTactile ? !b.tactile() : b.tactile()
               )
            );
            this.changedBands(bands);
         } catch (IllegalArgumentException var11) {
            this.propertyMessage = var11.getMessage();
         }
      }
   }

   private void sectionControls() {
      int w = this.canvasWidth();
      int r = w - 204;
      int mid = 202;
      this.bandIndex = Mth.clamp(this.bandIndex, 0, this.profile.bands().size() - 1);
      CrossSection.Band band = this.profile.bands().get(this.bandIndex);

      for (int i = 0; i < components.length; i++) {
         int slot = i;
         this.control(20, 100 + i * 28, 155, 24, components[i].label, this.addComponent == i, () -> {
            this.addComponent = slot;
            this.init();
         });
      }

      int x = mid + 15;
      int space = r - x - 18;
      double total = this.profile.width();
      double pos = 0.0;

      for (int i = 0; i < this.profile.bands().size(); i++) {
         int slot = i;
         CrossSection.Band b = this.profile.bands().get(i);
         int l = x + (int)Math.round(space * pos / total);
         pos += b.width();
         int next = x + (int)Math.round(space * pos / total);

         String arrow = switch (b.direction()) {
            case FORWARD -> "→";
            case REVERSE -> "←";
            case BOTH -> "↔";
            case NONE -> "·";
         };
         String var25;
         if (b.direction() == CrossSection.Flow.NONE) {
            switch (b.kind()) {
               case WALK:
                  var25 = "步";
                  break;
               case CURB:
                  var25 = "缘";
                  break;
               case PLANTING:
                  var25 = "绿";
                  break;
               case MEDIAN:
                  var25 = "中分";
                  break;
               case BARRIER:
                  var25 = "栏";
                  break;
               case NOISE_WALL:
                  var25 = "墙";
                  break;
               default:
                  var25 = "·";
            }
         } else {
            var25 = arrow;
         }

         String caption = var25;
         this.addRenderableWidget(new EditorStyle.BandSlot(l, Math.max(2, next - l), caption, b, slot == this.bandIndex, () -> {
            if (this.applyBand()) {
               this.bandIndex = slot;
               this.dragBand = slot;
               this.init();
            }
         }));
      }

      this.widthBox = this.materialBox = this.liftBox = this.plantSpacingBox = this.lampSpacingBox = null;
      this.control(r + 13, 97, 81, 24, "基本参数", !this.furniturePage, () -> {
         if (this.applyBand()) {
            this.furniturePage = false;
            this.init();
         }
      });
      this.control(r + 99, 97, 82, 24, "路侧设施", this.furniturePage, () -> {
         if (this.applyBand()) {
            this.furniturePage = true;
            this.init();
         }
      });
      if (this.furniturePage) {
         if (band.kind() == CrossSection.Kind.PLANTING || band.kind() == CrossSection.Kind.WALK) {
            this.control(r + 15, 130, 166, 23, "种植 · " + band.planting().label, false, () -> this.changeFurniture(true, false, false));
            this.plantSpacingBox = this.field(r + 78, 159, 101, Double.toString(band.spacing()), "株距");
            if (band.kind() == CrossSection.Kind.WALK) {
               this.control(r + 15, 188, 166, 22, "盲道 · " + (band.tactile() ? "开" : "关"), band.tactile(), () -> this.changeFurniture(false, true, false));
               int finish = WALK_FINISHES.indexOf(band.material().replace("minecraft:", ""));
               this.control(r + 15, 215, 166, 22, finish < 0 ? "自定义铺装" : WALK_FINISH_NAMES.get(finish), false, () -> this.changeFurniture(false, false, true));
            }
         }

         this.control(
            r + 15,
            249,
            166,
            23,
            "高架中分 · " + this.profile.medianConversion().label,
            false,
            () -> {
               if (this.applyBand()) {
                  CrossSection.MedianConversion[] modes = CrossSection.MedianConversion.values();
                  this.profile = new CrossSection(
                     "custom",
                     this.profile.version() + 1,
                     this.profile.bands(),
                     this.profile.dashedCenter(),
                     this.profile.markings(),
                     this.profile.roadClass(),
                     modes[(this.profile.medianConversion().ordinal() + 1) % modes.length],
                     this.profile.lighting(),
                     this.profile.bridge(),
                     this.profile.speedLimit(),
                     this.profile.roadName()
                  );
                  this.invalidate();
                  this.init();
               }
            }
         );
         this.control(r + 15, 281, 83, 23, "道路灯 · " + this.profile.lighting().side().label, false, () -> {
            if (this.applyBand()) {
               StreetLights.Side[] sides = StreetLights.Side.values();
               StreetLights.Config light = this.profile.lighting();
               this.setLighting(new StreetLights.Config(sides[(light.side().ordinal() + 1) % sides.length], light.spacing(), light.sidewalk()));
               this.invalidate();
               this.init();
            }
         });
         this.control(r + 100, 281, 82, 23, "步道灯 · " + (this.profile.lighting().sidewalk() ? "开" : "关"), this.profile.lighting().sidewalk(), () -> {
            if (this.applyBand()) {
               StreetLights.Config light = this.profile.lighting();
               this.setLighting(new StreetLights.Config(light.side(), light.spacing(), !light.sidewalk()));
               this.invalidate();
               this.init();
            }
         });
         this.lampSpacingBox = this.field(r + 78, 316, 101, Double.toString(this.profile.lighting().spacing()), "路灯间距");
      }

      int bw = Math.max(24, (space - 8) / 4);
      this.control(x, 375, bw, 28, "添加组件", false, () -> this.addBandAt(this.bandIndex + 1));
      this.control(x + bw + 2, 375, bw, 28, "镜像", false, () -> {
         List<CrossSection.Band> bands = StandardSections.mirror(this.profile).bands();
         this.bandIndex = bands.size() - 1 - this.bandIndex;
         this.changedBands(bands);
      });
      this.control(x + 2 * bw + 4, 375, bw, 28, "删除", false, () -> {
         if (this.profile.bands().size() != 1) {
            ArrayList<CrossSection.Band> bands = new ArrayList<>(this.profile.bands());
            bands.remove(this.bandIndex);
            this.changedBands(bands);
         }
      });
      this.control(x + 3 * bw + 6, 375, bw, 28, "保存预设", true, this::saveProfile);
      if (!this.furniturePage) {
         this.widthBox = this.field(r + 16, 151, 164, String.valueOf(band.width()), "组件宽度");
         this.control(r + 92, 252, 90, 22, "取手持方块", false, () -> {
            String id = SurfaceDecorations.material(this.mc.player.getMainHandItem());
            if (id.isEmpty()) {
               this.propertyMessage = "请在主手持有方块";
            } else {
               this.materialBox.setValue(id);
               if (this.applyBand()) {
                  this.propertyMessage = "已取用 " + id;
               }
            }
         });
         this.materialBox = this.field(r + 16, 280, 164, band.material(), "组件材质");
         this.materialBox.setMaxLength(32767);
         this.materialBox.setValue(band.material());
         this.liftBox = this.field(r + 16, 342, 164, String.valueOf(band.height()), "组件高差");

         this.control(
            r + 15,
            203,
            167,
            26,
            switch (band.direction()) {
               case FORWARD -> "正向 →";
               case REVERSE -> "反向 ←";
               case BOTH -> "双向 ↔";
               case NONE -> "无方向";
            },
            false,
            () -> {
               if (this.applyBand()) {
                  ArrayList<CrossSection.Band> bands = new ArrayList<>(this.profile.bands());
                  CrossSection.Band value = bands.get(this.bandIndex);

                  CrossSection.Flow flow = switch (value.direction()) {
                     case FORWARD -> CrossSection.Flow.REVERSE;
                     case REVERSE -> value.kind() == CrossSection.Kind.MOTOR ? CrossSection.Flow.BOTH : CrossSection.Flow.NONE;
                     case BOTH -> CrossSection.Flow.NONE;
                     case NONE -> CrossSection.Flow.FORWARD;
                  };
                  bands.set(
                     this.bandIndex,
                     new CrossSection.Band(
                        value.id(), value.kind(), flow, value.width(), value.height(), value.material(), value.planting(), value.spacing(), value.tactile()
                     )
                  );
                  this.changedBands(bands);
               }
            }
         );
      }

      this.control(r + 15, 384, 167, 25, "应用参数", false, this::applyBand);
      int slot = (w - 22) / 5;
      this.control(12, 466, slot - 4, 30, "预设库", false, () -> {
         if (this.applyBand()) {
            this.roadPresets = new RoadPresetPanel(this, choice -> {
               this.roadPresets = null;
               if (choice != null) {
                  this.profile = choice.profile();
                  this.bandIndex = 0;
                  this.presetName = choice.custom() ? choice.name() : "自定义横截面";
                  this.libraryGroup = choice.custom() ? "自定义" : this.profile.roadClass() == CrossSection.RoadClass.HIGHWAY ? "高速" : "普通";
                  this.propertyMessage = "已选用 " + choice.label();
               }
               this.init();
            });
            this.init();
         }
      });
      this.control(12 + slot, 466, slot - 4, 30, "自定义横截面", true, () -> {});
      this.control(12 + 2 * slot, 466, slot - 4, 30, "另存为新版本", false, this::saveProfile);
      boolean lockedSection = this.lockedRampSectionSelection();
      EditorStyle.Control applySection = this.control(12 + 3 * slot, 466, slot - 4, 30, lockedSection ? "所选匝道断面固定" : "应用选中路段", false, () -> {
         if (this.applyBand()) {
            this.mode = "绘制";
            this.batch("profile", null);
            this.init();
         }
      });
      applySection.active = !this.selection.isEmpty() && !lockedSection;
      if (lockedSection) {
         applySection.setTooltip(Tooltip.create(Component.literal("该匝道的汇出或汇入方式固定使用单车道无应急带断面")));
      }

      this.control(12 + 4 * slot, 466, slot - 4, 30, "返回", false, () -> {
         if (this.applyBand()) {
            this.mode = "绘制";
            this.init();
         }
      });
   }

   private void setLighting(StreetLights.Config lighting) {
      this.profile = new CrossSection(
         "custom",
         this.profile.version() + 1,
         this.profile.bands(),
         this.profile.dashedCenter(),
         this.profile.markings(),
         this.profile.roadClass(),
         this.profile.medianConversion(),
         lighting,
         this.profile.bridge(),
         this.profile.speedLimit(),
         this.profile.roadName()
      );
   }

   private boolean applyBand() {
      CrossSection.Band b = this.profile.bands().get(this.bandIndex);

      try {
         String mat = this.materialBox == null ? b.material() : this.materialBox.getValue().strip();
         if (!mat.equals("splineroads:road/asphalt")) {
            ResourceLocation key = ResourceLocation.tryParse(mat);
            if (key == null || !BuiltInRegistries.BLOCK.containsKey(key)) {
               throw new IllegalArgumentException("未知的方块材质");
            }
         }

         CrossSection.Band changed = new CrossSection.Band(
            b.id(),
            b.kind(),
            b.direction(),
            this.widthBox == null ? b.width() : Double.parseDouble(this.widthBox.getValue()),
            this.liftBox == null ? b.height() : Double.parseDouble(this.liftBox.getValue()),
            mat,
            b.planting(),
            this.plantSpacingBox == null ? b.spacing() : Double.parseDouble(this.plantSpacingBox.getValue()),
            b.tactile()
         );
         StreetLights.Config lighting = new StreetLights.Config(
            this.profile.lighting().side(),
            this.lampSpacingBox == null ? this.profile.lighting().spacing() : Double.parseDouble(this.lampSpacingBox.getValue()),
            this.profile.lighting().sidewalk()
         );
         if (!lighting.equals(this.profile.lighting())) {
            this.setLighting(lighting);
         }

         if (!changed.equals(b)) {
            ArrayList<CrossSection.Band> bands = new ArrayList<>(this.profile.bands());
            bands.set(this.bandIndex, changed);
            this.changedBands(bands);
         }

         return true;
      } catch (IllegalArgumentException var6) {
         this.propertyMessage = var6 instanceof NumberFormatException ? "请输入有效的宽度和高差" : var6.getMessage();
         return false;
      }
   }

   private void saveProfile() {
      if (this.applyBand()) {
         this.naming = true;
         this.init();
      }
   }

   private void nameControls() {
      int x = this.canvasWidth() / 2 - 130;
      this.nameBox = this.field(x + 12, 227, 232, this.presetName, "预设名称");
      this.setInitialFocus(this.nameBox);
      this.control(x + 12, 267, 110, 26, "保存", true, () -> {
         try {
            RoadLibrary.Entry saved = RoadLibrary.save(this.nameBox.getValue(), this.profile);
            this.presetName = saved.name();
            this.profile = saved.profile();
            this.naming = false;
            this.propertyMessage = "已保存到 sr_roads · " + this.presetName + " v" + this.profile.version();
            this.init();
         } catch (IllegalArgumentException | IOException var2) {
            this.propertyMessage = var2.getMessage();
         }
      });
      this.control(x + 132, 267, 110, 26, "取消", false, () -> {
         this.naming = false;
         this.init();
      });
   }

   private String structureSummary() {
      if (this.mode.equals("框选") && !this.selection.isEmpty()) {
         List<RoadGraph.Structure> existing = this.selection
            .keySet()
            .stream()
            .map(CityEditor::surface)
            .filter(Objects::nonNull)
            .map(s -> s.segment().edge().structure())
            .distinct()
            .toList();
         return existing.size() == 1 ? existing.get(0).label : "多种结构";
      } else {
         return this.structure == RoadGraph.Structure.ELEVATED ? "桥梁" : (this.structure.tunnel() ? "隧道" : this.structure.label);
      }
   }

   private void openBridge(boolean editing) {
      this.openStructureDesign(editing, false);
   }

   private void openStructureDesign(boolean editing, boolean tunnel) {
      this.tunnelPanel = tunnel;
      RoadGraph.Structure existing = editing ? this.inspected().segment().edge().structure() : this.structure;
      this.tunnelType = existing == RoadGraph.Structure.ARCH_TUNNEL ? existing : RoadGraph.Structure.TUNNEL;
      BridgeDesign.Settings design = editing ? this.inspected().segment().edge().profile().bridge() : this.draftProfile().bridge();
      this.bridgeExtension = design.extension();
      this.tunnelWall = design.tunnelWall();
      this.bridgeDepth = Double.toString(design.tunnelDepth());
      this.editingBridge = editing;
      this.bridgePanel = true;
      this.bridgeType = design.type();
      this.bridgeSpan = Double.toString(design.span());
      this.bridgeRise = Double.toString(design.rise());
      this.bridgeGrade = Double.toString(design.equals(BridgeDesign.Settings.DEFAULT) && !(editing && tunnel && existing.tunnel()) ? 6.0 : design.maxGrade() * 100.0);
      this.propertyMessage = "";
      this.init();
   }

   private void bridgeControls() {
      int x = this.canvasWidth() / 2 - 150;
      if (this.tunnelPanel) {
         this.control(x + 15, 133, 270, 26, "洞型 · " + this.tunnelType.label, false, () -> {
            this.tunnelType = this.tunnelType == RoadGraph.Structure.TUNNEL ? RoadGraph.Structure.ARCH_TUNNEL : RoadGraph.Structure.TUNNEL;
            this.init();
         });
      } else {
         this.control(x + 15, 133, 270, 26, "桥型 · " + this.bridgeType.label, false, () -> {
            BridgeDesign.Type[] types = BridgeDesign.Type.values();
            this.bridgeType = types[(this.bridgeType.ordinal() + 1) % types.length];
            this.bridgeSpan = Double.toString(this.bridgeType.span);
            this.init();
         });
      }

      if (!this.tunnelPanel) {
         this.field(x + 16, 188, 266, this.bridgeSpan, "桥跨（米）").setResponder(v -> this.bridgeSpan = v);
      }

      if (this.tunnelPanel) {
         this.field(x + 16, 191, 266, this.bridgeDepth, "下潜深度（米）").setResponder(v -> this.bridgeDepth = v);
         this.control(x + 15, 280, 270, 25, "双向中央墙 · " + (this.tunnelWall ? "开" : "关（沿用截面）"), this.tunnelWall, () -> {
            this.tunnelWall = !this.tunnelWall;
            this.init();
         });
      } else {
         this.field(x + 16, 236, 266, this.bridgeRise, "桥面抬升（米）").setResponder(v -> this.bridgeRise = v);
      }

      this.field(x + 16, this.tunnelPanel ? 246 : 284, 266, this.bridgeGrade, "参考坡度（%）").setResponder(v -> this.bridgeGrade = v);
      this.control(x + 15, 313, 270, 25, "接坡自动延长 · " + this.bridgeExtension.label, false, () -> {
         BridgeDesign.Extension[] entries = BridgeDesign.Extension.values();
         this.bridgeExtension = entries[(this.bridgeExtension.ordinal() + 1) % entries.length];
         this.init();
      });
      this.control(x + 15, 346, 92, 27, "返回", false, () -> {
         this.bridgePanel = false;
         this.init();
      });
      this.control(
         x + 114,
         346,
         171,
         27,
         this.editingBridge ? "预览改建" : "应用设置",
         true,
         () -> {
            try {
               BridgeDesign.Settings design = new BridgeDesign.Settings(
                  this.bridgeType,
                  Double.parseDouble(this.bridgeSpan),
                  Double.parseDouble(this.bridgeRise),
                  Double.parseDouble(this.bridgeGrade) / 100.0,
                  Double.parseDouble(this.bridgeDepth),
                  this.bridgeExtension,
                  this.tunnelWall
               );
               this.profile = this.profile.withBridge(design);
               if (this.drawingProfile != null) {
                  this.drawingProfile = this.drawingProfile.withBridge(design);
               }

               this.structure = this.tunnelPanel ? this.tunnelType : RoadGraph.Structure.ELEVATED;
               this.bridgePanel = false;
               this.structureMenu = false;
               this.invalidate();
               if (this.editingBridge) {
                  this.batch("bridgeDesign", null);
               } else if (this.end != null) {
                  this.prepare();
               }

               this.init();
            } catch (IllegalArgumentException var2) {
               this.propertyMessage = var2 instanceof NumberFormatException ? "请输入有效数值" : var2.getMessage();
            }
         }
      );
   }

   private void closeHeightSettings() {
      this.showClearance = false;
      this.structureMenu = false;
      this.init();
   }

   private void structureChoices(int r) {
      this.structureChoices(r, 355);
   }

   private void structureChoices(int r, int top) {
      boolean railway = this.mode.equals("框选") && this.inspected() != null && !this.inspected().segment().edge().rail().sources().isEmpty();
      RoadGraph.Structure[] choices = Arrays.stream(RoadGraph.Structure.values())
         .filter(v -> railway ? v != RoadGraph.Structure.ARCH_TUNNEL : v != RoadGraph.Structure.ELEVATED && !v.tunnel())
         .toArray(RoadGraph.Structure[]::new);

      for (int i = 0; i < choices.length; i++) {
         RoadGraph.Structure value = choices[i];
         this.control(r + 13 + i % 3 * 64, top + i / 3 * 27, 61, 24, value.label, this.structureSummary().equals(value.label), () -> {
            this.structure = value;
            this.structureMenu = false;
            this.invalidate();
            if (this.mode.equals("框选") && !this.selection.isEmpty()) {
               this.batch("structure", null);
            } else if (this.end != null) {
               this.prepare();
            }

            this.init();
         });
      }

      if (!railway) {
         boolean editing = this.mode.equals("框选") && this.inspected() != null;
         this.control(r + 77, top + 27, 61, 24, "桥梁", false, () -> this.openBridge(editing));
         this.control(r + 141, top + 27, 61, 24, "隧道", false, () -> this.openStructureDesign(editing, true));
      }

      this.control(r + 81, top + (railway ? 81 : 55), 121, 22, "返回高度设置", false, () -> {
         this.structureMenu = false;
         this.init();
      });
   }

   private void catalog(String group) {
      if (this.railMode) {
         this.railMode = false;
         this.reset();
      }

      this.libraryGroup = group;
      this.catalog = group;
      this.catalogPage = 0;
      this.catalogFilter = RoadLibrary.Filter.ALL;
      this.catalogQuery = "";
      this.roadCatalog = RoadLibrary.load();
      this.refreshCatalog();
      this.init();
   }

   private void refreshCatalog() {
      RoadLibrary.Search result = this.roadCatalog.search(this.catalog, this.catalogQuery, this.catalogFilter);
      this.choices = result.matches();
      this.favoriteProfiles = result.favorites();
      if (!this.roadCatalog.warning().isEmpty()) this.status = this.roadCatalog.warning();
   }

   private void remember(RoadLibrary.Entry choice, boolean favorite) {
      try {
         this.roadCatalog.remember(choice, favorite);
      } catch (IOException var4) {
         this.status = "无法保存道路库偏好";
      }
   }

   private void catalogControls() {
      int rows = 4;
      this.searchField = this.field(19, 185, 150, this.catalogQuery, "搜索道路");
      this.searchField.setHint(EditorStyle.styled("搜索名称 / ID"));
      this.searchField.setResponder(value -> {
         this.catalogQuery = value;
         this.catalogPage = 0;
         this.refreshCatalog();
         this.init();
         this.setFocused(this.searchField);
         this.searchField.setCursorPosition(value.length());
      });
      int col = 0;

      for (RoadLibrary.Filter filter : RoadLibrary.Filter.values()) {
         this.control(19 + col++ * 51, 210, 48, 20, filter.label, this.catalogFilter == filter, () -> {
            this.catalogFilter = filter;
            this.catalogPage = 0;
            this.refreshCatalog();
            this.init();
         });
      }

      for (int i = 0; i < rows && this.catalogPage * rows + i < this.choices.size(); i++) {
         RoadLibrary.Entry choice = this.choices.get(this.catalogPage * rows + i);
         int y = 235 + i * 25;
         this.control(
            19,
            y,
            122,
            23,
            choice.label(),
            this.profile.equals(choice.profile()),
            () -> {
               if (this.mode.equals("框选") || this.mode.equals("节点")) {
                  this.mode = "绘制";
               }

               this.remember(choice, false);
               this.profile = choice.profile();
               this.bandIndex = 0;
               this.presetName = choice.custom() ? choice.name() : "自定义横截面";

               if (this.start != null && this.mode.equals("绘制")) {
                  this.drawingProfile = this.profile;
                  this.invalidate();
                  if (this.end != null) {
                     this.rebuild(this.end);
                     this.prepare();
                  }
               }

               this.catalog = "";
               this.init();
            }
         );
         this.control(144, y, 25, 23, this.favoriteProfiles.contains(choice.key()) ? "★" : "☆", this.favoriteProfiles.contains(choice.key()), () -> {
            this.remember(choice, true);
            this.refreshCatalog();
            this.catalogPage = Math.min(this.catalogPage, Math.max(0, (this.choices.size() - 1) / rows));
            this.init();
         });
      }

      this.control(19, 343, 44, 24, "上一页", false, () -> {
         this.catalogPage--;
         this.init();
      }).active = this.catalogPage > 0;
      this.control(67, 343, 47, 24, "下一页", false, () -> {
         this.catalogPage++;
         this.init();
      }).active = (this.catalogPage + 1) * rows < this.choices.size();
      this.control(117, 343, 51, 24, "关闭", false, () -> {
         this.catalog = "";
         this.init();
      });
   }

   private static void label(GuiGraphics g, String text, int x, int y, float size) {
      EditorStyle.label(g, text, x, y, size, -1510925);
   }

   private static void muted(GuiGraphics g, String text, int x, int y) {
      EditorStyle.label(g, text, x, y, 1.2F, -5456447);
   }

   private static void panel(GuiGraphics g, int x, int y, int w, int h) {
      EditorStyle.box(g, x, y, w, h, -182966225, -12363423);
   }

   private void terrainControls() {
      int left = this.canvasWidth() / 2 - 182;
      this.control(left + 12, 365, 60, 25, "上一页", false, () -> this.page(-1)).active = this.terrainPreview.getInt("Page") > 0;
      this.control(left + 77, 365, 60, 25, "下一页", false, () -> this.page(1)).active = this.terrainPreview.getInt("Page") + 1
         < this.terrainPreview.getInt("Pages");
      this.control(left + 153, 365, 102, 25, "确认建造", true, this::submit);
      this.control(left + 263, 365, 89, 25, "返回预览", false, this::dismissTerrainConfirmation);
   }

   private void page(int direction) {
      if (this.queuedDraft != null) {
         this.requestDraftJob("page", this.terrainPreview.getInt("Page") + direction);
      } else {
         UUID active = this.batchToken != null ? this.batchToken : this.token;
         if (active != null) {
            CompoundTag msg = EditorNetwork.message("terrainPage");
            msg.putUUID("Token", active);
            msg.putInt("Page", this.terrainPreview.getInt("Page") + direction);
            msg.putLong("Request", this.request);
            EditorNetwork.send(msg);
         }
      }
   }

   private void drawChanges(GuiGraphics g) {
      int left = this.canvasWidth() / 2 - 182;
      g.fill(0, 0, this.canvasWidth(), 506, -1758380734);
      panel(g, left, 98, 364, 307);
      label(g, "建造前确认 · 方块差量", left + 13, 110, 1.7F);
      muted(
         g,
         "共 "
            + this.terrainPreview.getInt("Count")
            + " 格     第 "
            + (this.terrainPreview.getInt("Page") + 1)
            + " / "
            + this.terrainPreview.getInt("Pages")
            + " 页",
         left + 14,
         140
      );
      ListTag rows = this.terrainPreview.getList("Deltas", 10);

      for (int i = 0; i < rows.size(); i++) {
         CompoundTag row = rows.getCompound(i);
         BlockPos pos = BlockPos.of(row.getLong("At"));
         String before = row.getString("From").replace("minecraft:", "");
         String after = row.getString("To").replace("minecraft:", "");
         label(g, pos.toShortString() + "   " + before + "  →  " + after, left + 15, 172 + i * 23, 1.09F);
      }
   }

   void gateArrow(GuiGraphics g, StreetDecor item, BoomGate.Travel travel) {
      double angle = Math.toRadians(15 * item.rotation);
      Point3 axis = new Point3(Math.cos(angle), 0.0, Math.sin(angle));
      Point3 center = item.foot.add(axis.mul(2.0)).add(new Point3(0.0, 1.25, 0.0)).add(axis.left().mul(-0.285));
      double[] a = this.project(center.sub(axis.left().mul(1.8)));
      double[] b = this.project(center.add(axis.left().mul(1.8)));
      if (a != null && b != null) {
         double dx = b[0] - a[0];
         double dy = b[1] - a[1];
         if (!(Math.hypot(dx, dy) < 1.0)) {
            PoseStack pose = g.pose();
            pose.pushPose();
            pose.translate((a[0] + b[0]) / (2.0F * this.scale()), (a[1] + b[1]) / (2.0F * this.scale()), 0.0);
            pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy, dx)));
            int w = Math.max(13, Math.min(40, (int)(Math.hypot(dx, dy) / (2.0F * this.scale()))));
            g.fill(-w, -1, w, 1, -10104595);

            for (int side : new int[]{1, -1}) {
               if (travel.sign == 0 || travel.sign == side) {
                  for (int i = 0; i < 7; i++) {
                     int x = side * (w - i);
                     g.fill(x - 1, -i, x + 1, i + 1, -10104595);
                  }
               }
            }

            pose.popPose();
         }
      }
   }

   private void drawToolbars(GuiGraphics g, int w) {
      g.fill(0, 0, w, 36, -182966225);
      g.fill(0, 459, w, 506, -182966225);
      EditorWordmark.draw(g, 14, 7, 166, 23);
   }

   private void renderPanels(GuiGraphics g) {
      if (this.helpPanel) {
         this.drawHelp(g);
      } else if (this.terrainDialog) {
         this.drawChanges(g);
      } else {
         if (this.metro() || this.zoning() || this.parking() || this.mode.equals("植树") || this.mode.equals("标线")) {
            this.drawToolbars(g, this.canvasWidth());
         }

         if (this.metro()) {
            this.metroPanel.draw(g, this.lastMouseX, this.lastMouseY);
            this.metroScene.hud(g);
            this.drawNotice(g, 12, false);
         } else if (this.zoning()) {
            this.zonePanel.draw(g, this.lastMouseX, this.lastMouseY);
            this.drawNotice(g, 12, false);
         } else if (this.parking()) {
            this.parkingPanel.draw(g);
            this.drawNotice(g, 12, false);
         } else if (this.mode.equals("植树")) {
            this.plantingPanel.draw(g);
            this.drawNotice(g, 12, false);
         } else if (this.mode.equals("标线")) {
            this.markingPanel.draw(g);
            this.drawNotice(g, 12, false);
         } else if (this.mode.equals("逐车道连接图")) {
            this.laneConnections.draw(g);
         } else if (this.mode.equals("施工任务")) {
            this.jobPanel.draw(g);
         } else if (this.editingDecor()) {
            this.selectedDecor.draw(g);
         } else if (this.editingFixture()) {
            this.fixturePanel.draw(g);
         } else if (this.mode.equals("龙门架")) {
            this.gantryPanel.draw(g);
         } else if (this.bridgePanel) {
            int x = this.canvasWidth() / 2 - 150;
            panel(g, x, 86, 300, 315);
            label(g, this.tunnelPanel ? "公路隧道设计" : "桥梁设计", x + 15, 102, 1.7F);
            if (!this.tunnelPanel) {
               muted(g, "桥跨 / m", x + 16, 167);
            }

            muted(g, this.tunnelPanel ? "下潜深度 / m" : "桥面抬升 / m", x + 16, this.tunnelPanel ? 170 : 215);
            muted(g, this.tunnelPanel ? "参考纵坡 / %（0 为默认值）" : "参考纵坡 / %", x + 16, this.tunnelPanel ? 225 : 263);

            if (!this.propertyMessage.isBlank()) {
               muted(g, this.propertyMessage, x + 15, 382);
            }
         } else if (this.snapPanel) {
            int r = this.right();
            panel(g, r, 48, 217, 405);
            label(g, "吸附规则", r + 14, 64, 1.6F);
            EditorStyle.fieldCaption(g, "高度 Y", "米", r + 13, 273, 90);
            EditorStyle.fieldCaption(g, "平行距离", "米", r + 110, 273, 90);
            EditorStyle.fitLabel(g, "平行距离为中心线距离，留空由起点确定", r + 13, 389, 190, 0.95F, -5456447);
            EditorStyle.fitLabel(g, "面板外：中键旋转 · 滚轮缩放", r + 13, 403, 190, 0.95F, -5456447);
            List<FormattedCharSequence> lines = EditorStyle.font().split(Component.literal(this.status), 190);

            for (int i = 0; i < Math.min(2, lines.size()); i++) {
               g.drawString(EditorStyle.font(), lines.get(i), r + 13, 424 + 11 * i, -5456447, false);
            }
         } else if (this.precise) {
            int r = this.right();
            panel(g, r, 48, 217, 345);
            label(g, "精确坐标", r + 14, 64, 1.6F);
            muted(g, "起点 X Y Z", r + 14, 92);
            muted(g, "终点 X Y Z", r + 14, 158);
            if (this.curved) {
               muted(g, this.circular ? "圆弧经过点 X Y Z" : "经过点 X Y Z（分号分隔）", r + 14, 224);
            }

            muted(g, this.status, r + 14, 359);
         } else if (this.speedPanel && this.mode.equals("框选")) {
            if (this.containsRail()) {
               int xx = this.right();
               panel(g, xx, 48, 217, this.railOnly() ? 285 : 150);
               label(g, this.railOnly() ? "铁路路基属性" : "混合选区", xx + 13, 65, 1.5F);
               muted(g, this.railOnly() ? "接触网 · 预览后确认" : "请分别选择公路或铁路路基", xx + 13, 109);
               this.drawNotice(g, 12, false);
            } else {
               int xx = this.right();
               panel(g, xx, 48, 217, 412);
               EditorStyle.fieldCaption(g, "整路绝对标高 Y", "米", xx + 13, 222, 190);
               label(g, "道路属性", xx + 13, 65, 1.5F);
               List<RoadGraph.Edge> edges = this.selectedEdges();
               boolean mixed = edges.stream().map(e -> List.of(e.profile(), e.structure(), e.leftBoundary(), e.rightBoundary())).distinct().limit(2L).count()
                  > 1L;
               muted(g, "已选 " + edges.size() + " 段 · " + (mixed ? "多种配置" : "相同配置"), xx + 13, 94);
               muted(g, "限速 km/h · 0 表示未设置", xx + 13, 122);
               this.drawNotice(g, 12, false);
            }
         } else if (this.roadPresets != null) {
            int width = this.canvasWidth();
            g.fill(0, 0, width, 506, -64670661);
            this.drawToolbars(g, width);
            this.roadPresets.draw(g, width);
         } else if (this.naming) {
            int xx = this.canvasWidth() / 2 - 130;
            panel(g, xx, 180, 260, 142);
            label(g, "保存横截面预设", xx + 12, 193, 1.5F);
            if (!this.propertyMessage.isBlank()) {
               muted(g, this.propertyMessage, xx + 12, 305);
            }
         } else {
            int w = this.canvasWidth();
            int r = this.right();
            if (this.mode.equals("边界 / 地形")) {
               this.boundaryPanel.draw(g);
            } else {
               boolean section = this.mode.equals("横截面");
               if (section) {
                  g.fill(0, 0, w, 506, -64670661);
               }

               this.drawToolbars(g, w);
               if ((this.drawingHud() || this.facilityRotationActive()) && this.hints) {
                  int xx = 192;
                  String wheel = this.facilityRotationActive() ? "Ctrl+滚轮旋转" : "Ctrl+滚轮调速";
                  EditorStyle.fitLabel(g, "WASD 平移 · " + wheel + " · 空格/Shift 升降", xx, 5, w - 225 - xx, 1.0F, -5456447);
                  EditorStyle.fitLabel(g, "中键旋转 · 滚轮缩放 · T 俯视 · F 聚焦", xx, 19, w - 225 - xx, 1.0F, -5456447);
               } else {
                  label(g, section ? "横截面编辑器" : "城市道路编辑器", Math.min(274, (int)(w * 0.29)), 11, 1.45F);
               }

               if (section) {
                  EditorStyle.label(g, "预设 / 自定义", w - 108, 13, 1.18F, -10104595);
               }

               if (this.freeRamp.active()) {
                  this.freeRamp.drawPanels(g);
               } else if (this.designScreen()) {
                  panel(g, r, 48, 217, this.rightPanelHeight(48));
                  label(
                     g,
                     this.mode.equals("自动立交")
                        ? (this.templateRoadPanel && this.placeTemplate ? "立交主路参数" : (this.styleList ? this.arms + " 向立交样式" : this.mode))
                        : this.mode,
                     r + 14,
                     62,
                     1.6F
                  );
                  String hint = this.mode.equals("自动立交")
                     ? (
                        this.placeTemplate
                           ? (
                              this.templateCenter == null
                                 ? "点选模板中心"
                                 : String.format(Locale.ROOT, "左键平移 · Ctrl+拖动升降 · Y %.2f · 右键取消", this.templateCenter.y() + this.templateShift.y)
                           )
                           : (this.existingDiamond() ? "选择上下两条主路 · 已选 " + this.selection.size() + " 条" : "按顺序点选主路，已选 " + this.selection.size() + " 段")
                     )
                     : (
                        this.mode.equals("路口")
                           ? "点选路口中心或一条接入道路"
                           : (
                              this.decorMode()
                                 ? (
                                    this.removingDecor
                                       ? "点击要移除的装饰设施"
                                       : "点击地面或路面放置"
                                          + (this.decorPreview == null ? this.decorKind.label : this.decorPreview.label())
                                          + " · 朝向 "
                                          + 15 * this.decorRotation
                                          + "°"
                                 )
                                 : "点选需要设置设施的道路"
                           )
                     );
                  if (this.modelMenu()) {
                     FacilityCatalog.Catalog catalog = FacilityCatalog.current();
                     if (catalog.byId().isEmpty()) {
                        muted(g, "sr_facilities 中没有可用模型", r + 13, 94);
                     }

                     hint = "将模型放入当前实例的 sr_facilities";
                  }

                  int infoWidth = Math.min(w - 25, 430);
                  panel(g, 12, 389, infoWidth, 60);
                  muted(g, this.blockMode() ? "手持：" + this.blockTool.held() + " · Ctrl+拖动升降" : hint, 20, 398);
                  List<FormattedCharSequence> lines = EditorStyle.font()
                     .split(
                        Component.literal(
                           this.blockMode()
                              ? this.blockTool.status() + " · 此处放置装饰；容器、红石等功能请用普通放置"
                              : (this.modelMenu() ? FacilityCatalog.current().errors().stream().findFirst().orElse("") : this.status)
                        ),
                        infoWidth - 18
                     );

                  for (int i = 0; i < Math.min(3, lines.size()); i++) {
                     g.drawString(EditorStyle.font(), lines.get(i), 20, 414 + 11 * i, -1510925, false);
                  }

                  if (this.decorMode()
                     && !this.removingDecor
                     && this.decorPreview != null
                     && this.decorPreview.gate != null
                     && this.gateMode == BoomGate.Mode.NEARBY) {
                     this.gateArrow(g, this.decorPreview, this.gateTravel);
                  }

                  if (!this.pairLabels.isEmpty()) {
                     label(g, String.join("   ", this.pairLabels), 15, 364, 0.95F);
                  }

                  if (this.mode.equals("自动立交")) {
                     if (this.templateRoadPanel && this.placeTemplate) {
                        muted(g, "点击上方切换主路 · 小地图高亮", r + 13, 120);
                        muted(
                           g,
                           DiamondLayout.matches(this.interchangeStyle) && this.selectedTemplateRoad().id().equals("main_2")
                              ? "每向 = 高架 + 2 · 中央绿化带"
                              : "双向总数，每个方向占一半",
                           r + 13,
                           207
                        );
                        if (!this.interchangeStyle.supportsSlowRoads(true)) {
                           muted(g, "此样式不支持人行道或非机动车道", r + 13, 299);
                        }

                        if (this.selectedTemplateRoad().id().equals("link")) {
                           muted(g, "包含中央连接段和两端过渡段", r + 13, 316);
                        }
                     } else if (!this.styleList && !this.placeTemplate) {
                        if (this.existingDiamond()) {
                           muted(g, "立交范围 / m · 128—4096", r + 13, 359);
                           muted(g, "无路口自动生成 · 多路口取两端", r + 13, 407);
                        }

                        muted(g, "车道、分隔、路灯继承既有主路", r + 13, 434);
                     }

                     if (!this.interchangePreview.isEmpty()) {
                        this.boundaryPanel
                           .planMap(
                              g,
                              this.interchangePreview,
                              this.planPorts,
                              this.planArmEnds,
                              this.issues,
                              this.templateRoadPanel && this.placeTemplate ? this.selectedTemplateRoad().id() : null
                           );
                     }

                     this.ringImpact.draw(g, 15, 239);
                  }

                  if (this.mode.equals("路口")) {
                     this.boundaryPanel.junctionMap(g, this.turnIndex);
                  }
               } else if (this.mode.equals("收费站")) {
                  this.tollPanel.draw(g, r);
               } else if (this.mode.equals("路内收费站")) {
                  this.inlinePanel.draw(g, r);
               } else if (this.mode.equals("路口信号")) {
                  this.signalPanel.draw(g, r);
               } else if (this.mode.equals("独立转弯车道")) {
                  panel(g, 10, 48, 166, 100);
                  label(g, "通行侧", 20, 65, 1.5F);
                  panel(g, r, 48, 217, this.rightPanelHeight(48));
                  label(g, "驶入方向 → 驶出方向", r + 13, 65, 1.3F);
                  EditorStyle.box(g, 12, 398, Math.min(w - 24, Math.max(180, EditorStyle.font().width(this.status) + 20)), 36, -182966225, -12363423);
                  EditorStyle.label(g, this.status, 20, 409, 1.0F, !this.slipChoices.isEmpty() && !this.slipError ? -1510925 : -38808);
               } else if (this.mode.equals("环岛")) {
                  panel(g, 10, 48, 166, 100);
                  label(g, "环岛", 20, 66, 1.6F);
                  panel(g, r, 48, 217, this.rightPanelHeight(48));
                  this.ringImpact.draw(g, 20, 199);
                  label(g, "环岛属性", r + 13, 62, 1.5F);
                  EditorStyle.fieldCaption(g, "中心线半径", Roundabouts.MIN_RADIUS + "–" + Roundabouts.MAX_RADIUS + " 米", r + 13, 88, 190);
                  label(g, this.status, 17, 417, 1.0F);
               } else if (section) {
                  int mid = 202;
                  int rightEdge = w - 204;
                  panel(g, 10, 56, 175, 374);
                  panel(g, mid, 56, rightEdge - mid - 10, 374);
                  panel(g, rightEdge, 56, 194, 374);
                  label(g, "组件库", 20, 72, 1.6F);
                  label(g, "横截面 · 自定义", mid + 14, 72, 1.6F);
                  label(g, "选中 · " + this.bandName(this.profile.bands().get(this.bandIndex)), rightEdge + 14, 72, 1.6F);
                  muted(g, String.format(Locale.ROOT, "道路宽度 %.2f m", this.profile.width()), mid + 14, 118);
                  if (this.furniturePage) {
                     if (this.plantSpacingBox != null) {
                        muted(g, "株距 (m)", rightEdge + 16, 164);
                     }

                     muted(g, "灯距 (m)", rightEdge + 16, 321);
                  } else {
                     muted(g, "宽度 (m)", rightEdge + 16, 133);
                     muted(g, "方向", rightEdge + 16, 180);
                     muted(g, "材质", rightEdge + 16, 261);
                     muted(g, "高差 (m)", rightEdge + 16, 321);
                  }

                  if (!this.propertyMessage.isBlank()) {
                     EditorStyle.fitLabel(g, this.propertyMessage, mid + 12, 409, rightEdge - mid - 36, 1.2F, EditorStyle.MUTED);
                  }
               } else {
                  panel(g, 10, 48, 167, this.libraryBottom - 48);
                  if (this.catalog.isEmpty() && (this.mode.equals("框选") || this.mode.equals("节点"))) {
                     panel(g, 10, 183, 167, this.selectionPanelBottom - 183);
                     muted(g, "已选 " + this.selection.size() + " 条道路", 16, 186);
                  }

                  if (!this.libraryClosed) {
                     int lanes = (int)this.profile.bands().stream().filter(b -> b.kind() == CrossSection.Kind.MOTOR).count();
                     label(g, this.railMode ? "沿轨道路基" : String.format(Locale.ROOT, "%d 车道  %.1f m", lanes, this.profile.width()), 23, 156, 1.3F);
                  }

                  panel(g, r, 48, 217, this.rightPanelHeight(48));
                  if (!this.propertiesClosed && this.movingObjects) {
                     muted(g, "平移距离 X Y Z（米）", r + 13, 92);
                  }

                  if (!this.propertiesClosed && this.taperPanel.open) {
                     muted(g, "接入点里程 (m)", r + 13, 89);
                     muted(g, "渐变长度 (m)", r + 111, 89);
                  }

                  if (!this.propertiesClosed && this.layerPanel) {
                     muted(g, "最低高度 Y", r + 13, 89);
                     muted(g, "最高高度 Y", r + 111, 89);
                     EditorStyle.fitLabel(g, "Tab 切换候选", r + 13, 306, 91, 1.0F, -5456447);
                  }

                  if (!this.propertiesClosed && !this.movingObjects && !this.layerPanel && !this.taperPanel.open && this.railMode) {
                     muted(g, "实轨 · 已选 " + this.railPairs.size() + " / 8 股", r + 14, 86);
                     muted(g, "轨旁设施", r + 14, 143);
                     if (this.railDetails) {
                        muted(g, "宽度（0 自动）", r + 13, 271);
                        muted(g, "净空 (m)", r + 111, 271);
                        muted(g, "柱距 (m)", r + 13, 317);
                        muted(g, "线高 (m)", r + 111, 317);
                     }
                  }

                  if (!this.propertiesClosed && !this.movingObjects && !this.layerPanel && !this.taperPanel.open && !this.railMode && !this.rampTool) {
                     muted(g, "道路模式", r + 14, 91);
                     muted(g, "高度 / 结构", r + 14, 145);
                     muted(g, "吸附", r + 14, 197);
                     muted(g, "地形边界", r + 14, 250);
                     if (this.showClearance && !this.structureMenu) {
                        muted(g, "净空 (m)", r + 13, 363);
                     }
                  }

                  int left = !this.catalog.isEmpty() || !this.mode.equals("框选") && !this.mode.equals("节点") ? 12 : 184;
                  this.drawNotice(g, left, this.draft != null);
                  int compass = r - 51;
                  panel(g, compass, 84, 40, 40);
                  label(g, "N", compass + 17, 87, 0.9F);
                  PoseStack pose = g.pose();
                  pose.pushPose();
                  pose.translate(compass + 20, 104.0F, 0.0F);
                  pose.mulPose(Axis.ZP.rotationDegrees(-this.yaw));
                  label(g, "▲", -5, -5, 1.2F);
                  pose.popPose();
                  label(g, Math.round(this.pitch) + "°", compass + 12, 113, 0.9F);
               }
            }
         }
      }
   }

   private void drawNotice(GuiGraphics g, int left, boolean withDraft) {
      this.noticeLeft = left;
      this.noticeTop = 454;
      if (withDraft || !this.status.isBlank() && !this.status.equals("点击地面放置起点")) {
         int mw = Math.min(440, this.right() - left - 12);
         if (mw < 35) {
            return;
         }

         List<FormattedCharSequence> lines = EditorStyle.font().split(Component.literal(this.status), mw - 18);
         int count = Math.min(3, lines.size());
         int panelHeight = 12 + count * 13 + (withDraft ? 16 : 0);
         int top = 453 - panelHeight;
         this.noticeTop = top;
         this.noticeRight = left + mw;
         panel(g, left, top, mw, panelHeight);
         int row = top + 6;
         if (withDraft) {
            double len = this.draft.length();
            Point3 first = this.draft.stations().get(0).center();
            Point3 last = this.draft.stations().get(this.draft.stations().size() - 1).center();
            String elevation = Math.abs(first.y() - last.y()) < 0.005
               ? String.format(Locale.ROOT, "Y %.2f", first.y())
               : String.format(Locale.ROOT, "Y %.2f → %.2f", first.y(), last.y());
            EditorStyle.fitLabel(
               g,
               String.format(Locale.ROOT, "%.1f m · %s", len, elevation) + (this.parkingMouth && this.parkingEdge() ? " · 已对齐停车场边缘" : ""),
               left + 9,
               row,
               mw - 18,
               1.1F,
               -1510925
            );
            row += 16;
         }

         for (int i = 0; i < count; i++) {
            g.drawString(EditorStyle.font(), lines.get(i), left + 9, row + i * 13, this.conflictAt == null ? -10104595 : -31618, false);
         }
      }
   }

   EditorStyle.Control control(int x, int y, int w, int h, String title, boolean selected, Runnable action) {
      return (EditorStyle.Control)this.addRenderableWidget(new EditorStyle.Control(x, y, w, h, title, selected, action));
   }

   private void dismissTerrainConfirmation() {
      this.terrainDialog = false;
      this.init();
   }

   private void submit() {
      if (this.freeRamp.active()) {
         this.freeRamp.submit();
      } else if (!this.waiting) {
         if (this.editingFixture() && !this.fixturePanel.currentTarget()) {
            this.invalidate();
            this.status = "路灯已变化，请返回选择后重新点选";
            this.init();
         } else if (this.nodeReview.active() && this.queuedDraft != null) {
            if (!this.nodeReview.ready()) {
               this.status = "整批节点仍在后台校验，可继续拖动或 Esc 取消";
            } else if (!this.terrainDialog && this.terrainPreview != null && this.terrainPreview.getInt("Count") > 0) {
               this.terrainDialog = true;
               this.init();
            } else {
               this.nextRequest();
               this.nodeReview.submit(this.request);
               this.requestDraftJob("build", 0);
               this.waiting = true;
               this.status = "正在提交整批节点修改";
               this.init();
            }
         } else if (this.queuedDraft != null && this.drawingJobPreview) {
            if (!this.drawingJobReady()) {
               this.status = "完整道路预览仍在后台校验，请稍候";
            } else if (!this.terrainDialog && this.terrainPreview.getInt("Count") > 0) {
               this.terrainDialog = true;
               this.init();
            } else {
               this.nextRequest();
               this.requestDraftJob("build", 0);
               this.waiting = true;
               this.status = "正在提交道路与路口";
               this.init();
            }
         } else if (this.queuedDraft != null) {
            if (this.mode.equals("环岛") && !this.ringJobReady()) {
               this.status = "环岛仍在预检，请稍候";
               return;
            }
            if ((this.accessPreview || this.mode.equals("路内收费站") || this.ringJobReady())
               && !this.terrainDialog
               && this.terrainPreview != null
               && this.terrainPreview.getString("Phase").equals("REVIEW")
               && this.terrainPreview.getInt("Count") > 0) {
               this.terrainDialog = true;
               this.init();
            } else {
               this.nextRequest();
               this.requestDraftJob(this.terrainDialog || this.ringJobReady() ? "build" : "startDraft", 0);
               this.waiting = true;
               this.status = this.terrainDialog ? "正在提交" : "正在读取施工规划";
               this.init();
            }
         } else if (this.terrainDialog
            || this.terrainPreview == null
            || this.terrainPreview.getInt("Count") <= 0
            || this.token == null && this.batchToken == null) {
            this.terrainDialog = false;
            if (this.batchToken != null) {
               CompoundTag msg = EditorNetwork.message("batchCommit");
               msg.putUUID("Token", this.batchToken);
               msg.putLong("Request", this.nextRequest());
               if (this.nodeReview.active()) {
                  this.nodeReview.submit(this.request);
               }

               EditorNetwork.send(msg);
               this.batchToken = null;
               this.waiting = true;
               this.init();
            } else if (this.end != null) {
               if (this.token != null) {
                  CompoundTag t = EditorNetwork.message("commit");
                  t.putUUID("Token", this.token);
                  t.putLong("Request", this.nextRequest());
                  EditorNetwork.send(t);
                  this.waiting = true;
                  this.token = null;
                  this.status = "正在提交";
                  this.init();
               }
            }
         } else {
            this.terrainDialog = true;
            this.init();
         }
      }
   }

   private void history(boolean undo) {
      if (!this.waiting) {
         if (!this.freeRamp.active() || (undo ? !this.freeRamp.state.undo() : !this.freeRamp.state.redo())) {
            if (!this.freeRamp.active() || this.freeRamp.state.start() == null) {
               if (this.metro()) {
                  this.metroPanel.forgetPreview();
               }

               if (this.zoning()) {
                  this.zonePanel.clear();
               }

               this.reset();
               CompoundTag t = EditorNetwork.message(undo ? "undo" : "redo");
               t.putLong("Request", this.request);
               this.historyRequest = this.request;
               this.historyUndo = undo;
               this.historyJob = null;
               this.historyPollAfter = 0L;
               EditorNetwork.send(t);
               this.waiting = true;
               this.status = undo ? "正在撤销" : "正在重做";
               this.init();
            }
         } else {
            this.freeRamp.selected = -1;
            this.freeRamp.changed(this.freeRamp.state.tuning());
            this.init();
         }
      }
   }

   private boolean receiveHistoryJob(CompoundTag tag) {
      if (this.historyRequest != this.request || tag.getLong("Request") != this.historyRequest) {
         return false;
      } else if (!tag.hasUUID("JobId")) {
         this.historyJob = null;
         this.historyRequest = -1L;
         return false;
      } else if (this.historyJob != null && !this.historyJob.equals(tag.getUUID("JobId"))) {
         return true;
      } else {
         this.historyJob = tag.getUUID("JobId");
         this.historyPollAfter = Util.getMillis() + 250L;
         boolean failed = tag.getBoolean("Error") || tag.getBoolean("Paused");
         boolean finished = Set.of("DONE", "CANCELLED").contains(tag.getString("Phase"));
         if (!failed && !finished) {
            this.waiting = true;
            this.status = (this.historyUndo ? "正在撤销道路" : "正在重做道路") + " · " + tag.getInt("Built") + " / " + tag.getInt("Total");
            this.init();
            return true;
         } else {
            this.waiting = false;
            this.historyJob = null;
            this.historyRequest = -1L;
            this.status = failed ? tag.getString(tag.getBoolean("Error") ? "Text" : "ErrorText") : (this.historyUndo ? "已撤销" : "已重做");
            this.selection.clear();
            this.init();
            return true;
         }
      }
   }

   private void copySelection() {
      this.clipboard.clear();
      this.clipboard.putAll(this.wholeSelection(this.selection));
      this.status = "已复制 " + this.clipboard.size() + " 段道路 · 指向目的地后 Ctrl+V";
   }

   private void batch(String op, Point3 delta) {
      this.batch(op, delta, false);
   }

   private boolean lockedRampSectionSelection() {
      for (UUID id : this.wholeSelection(this.selection).keySet()) {
         CityEditor.Surface surface = CityEditor.surface(id);
         if (surface != null) {
            RampOptions options = surface.segment().edge().rampOptions();
            if (options != null && !options.allowsCustomSection()) {
               return true;
            }
         }
      }

      return false;
   }

   private void batch(String op, Point3 delta, boolean manualQueue) {
      if (op.equals("profile") && this.lockedRampSectionSelection()) {
         this.status = "该匝道固定使用单车道无应急带断面";
         this.init();
      } else {
         Map<UUID, Long> selected = switch (op) {
            case "copy" -> this.clipboard;
            case "reverseTraffic" -> this.directionSelection();
            case "roadName", "speedLimit" -> this.propertySelection(this.selection);
            case "move", "profile", "delete", "boundary", "structure", "bridgeDesign", "elevation", "bakeDeck" -> this.wholeSelection(this.selection);
            default -> this.selection;
         };
         if (!this.waiting && (!selected.isEmpty() || op.equals("roundabout") || op.equals("interchange"))) {
            CompoundTag msg = EditorNetwork.message("batchPrepare");
            if (manualQueue) {
               msg.putBoolean("ManualQueue", true);
            }

            ListTag list = new ListTag();
            selected.forEach((id, rev) -> {
               CompoundTag item = new CompoundTag();
               item.putUUID("Id", id);
               item.putLong("Version", rev);
               list.add(item);
            });
            msg.put("Selected", list);
            msg.putString("Op", op);
            if (op.equals("railWire")) {
               msg.putBoolean("Wire", this.requestedWire);
            }

            if (op.equals("railFence")) {
               msg.putString("Fence", this.requestedFence.name());
            }

            if (op.equals("interchange")) {
               if (this.existingDiamond()) {
                  double range;
                  try {
                     range = Double.parseDouble(this.diamondRange.trim());
                  } catch (NumberFormatException var10) {
                     this.status = "请输入有效的菱形立交范围";
                     return;
                  }

                  if (!Double.isFinite(range) || range < 128.0 || range > 4096.0) {
                     this.status = "菱形立交范围应为 128 至 4096 米";
                     return;
                  }

                  msg.putDouble("DiamondRange", range);
               }

               if (manualQueue && this.inspection != null) {
                  msg.putUUID("Inspection", this.inspection);
               }

               msg.putBoolean("AdjustEndpoints", this.adjustEndpoints);
               msg.putBoolean("AllowLowering", this.allowLowering);
               msg.putBoolean("Place", this.placeTemplate);
               msg.putBoolean("LayoutPreview", !manualQueue);
               if (this.interchangeStyle.selectableLoops()) {
                  msg.putInt("LoopMask", this.loopMask);
               }

               msg.putBoolean("TrumpetToll", this.trumpetToll && this.interchangeStyle == InterchangeLayout.Style.DOUBLE_TRUMPET);
               msg.putString("Style", this.interchangeStyle.name());
               msg.putBoolean("Mirror", this.mirrored);
               msg.putInt("Angle", this.templateAngle);
               msg.putIntArray("Pairs", Arrays.copyOf(this.portMap, this.arms));
               if (this.templateCenter != null) {
                  msg.put("Center", GraphStorage.point(this.templateCenter));
               }

               if (this.placeTemplate) {
                  InterchangeOptions.writeRoads(msg, this.interchangeStyle, this.templateOptions());
               }
            }

            if (op.equals("elevation")) {
               msg.putDouble("Elevation", Double.parseDouble(this.elevationInput));
            }

            if (op.equals("roadName")) {
               msg.putString("RoadName", this.roadNameInput);
            }

            if (op.equals("speedLimit")) {
               msg.putInt("SpeedLimit", Integer.parseInt(this.limitInput));
            }

            if (op.equals("restoreSlip")) {
               msg.putUUID("Node", this.templateNode);
            }

            if (op.equals("turn") || op.equals("slip") || op.equals("restoreSlip")) {
               msg.putUUID("DraftId", this.draftId);
            }

            if (op.equals("slip")) {
               msg.putUUID("Node", this.templateNode);
               msg.putUUID("Main", this.slipChoice.from());
               msg.putUUID("ToArm", this.slipChoice.to());
               msg.putBoolean("LeftTraffic", this.slipLeft);
            }

            if (op.equals("roundabout")) {
               if (this.editRing != null) {
                  msg.putUUID("Ring", this.editRing);
               }

               msg.put("Center", GraphStorage.point(this.ringCenter));
               msg.putDouble("Radius", Double.parseDouble(this.ringRadius.trim()));
               msg.putInt("Lanes", this.ringLanes);
               msg.putBoolean("LeftTraffic", this.ringLeft);
               msg.putBoolean("OuterRail", this.ringRail);
               msg.putBoolean("Planted", this.ringPlanted);
               msg.putString("Structure", this.structure.name());
               msg.putDouble("Clearance", Double.parseDouble(this.clearance));
            }

            if (op.equals("profile") || op.equals("bridgeDesign")) {
               GraphStorage.writeProfile(msg, this.profile);
            }

            if (op.equals("inlineToll")) {
               msg.putDouble("Station", this.inlinePanel.localMeter());
            }

            if (op.equals("inlineToll") || op.equals("refitToll")) {
               msg.put("Toll", GraphStorage.toll(this.inlinePanel.config()));
               msg.putUUID("DraftId", this.draftId);
            }

            if (op.equals("gantry") && this.gantryEdit != null) {
               msg.merge(this.gantryEdit);
            }

            if (op.equals("structure") || op.equals("bridgeDesign")) {
               msg.putString("Structure", this.structure.name());
            }

            if (op.equals("boundary") && this.boundaryEdit != null) {
               msg.merge(this.boundaryEdit);
            }

            if (Set.of("turn", "signal", "rampSign", "junctionFixture", "streetLight").contains(op) && this.turnEdit != null) {
               msg.merge(this.turnEdit);
            }

            if (op.equals("taper") && this.taperRequest != null) {
               msg.merge(this.taperRequest);
            }

            if (op.equals("split")) {
               msg.putDouble("Fraction", 0.5);
            }

            if (delta != null) {
               msg.put("Offset", GraphStorage.point(delta));
            }

            if (op.equals("node")) {
               msg.putUUID("Node", this.dragNode);
               msg.put("Position", GraphStorage.point(this.dragPosition));
            }

            if (op.equals("handle")) {
               msg.putBoolean("Outgoing", this.outgoingHandle);
               msg.put("Position", GraphStorage.point(this.dragPosition));
            }

            boolean interchange = op.equals("interchange");
            if (interchange && manualQueue && this.inspection != null) {
               this.inspectionRequested = false;
               this.inspection = null;
            }

            this.invalidate();
            msg.putLong("Request", this.request);
            if (interchange) {
               this.inspectionRequested = !manualQueue;
               this.waiting = manualQueue;
            }

            EditorNetwork.send(msg);
            this.status = "正在计算影响范围";
         } else {
            this.status = "请先选择路段";
         }
      }
   }

   public boolean isPauseScreen() {
      return false;
   }

   void opticalPose(ComputeCameraAngles event) {
      if (event.getCamera().getEntity() == this.camera) {
         event.getCamera().setPosition(this.camera.position());
         event.setYaw(this.yaw);
         event.setPitch(this.pitch);
         event.setRoll(0.0F);
      }
   }

   private Vec3 zonePoint(double x, double y, UUID road) {
      if (road != null) {
         Camera view = this.mc.gameRenderer.getMainCamera();
         Vec3 origin = view.getPosition();
         Vec3 dir = view.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
         Iterator var9 = ContinuousCollision.roadHits(
               this.mc.level, origin, dir, 510.0, this.zonePanel.dragging() ? this.zonePanel::containsEdge : road::equals
            )
            .iterator();
         if (var9.hasNext()) {
            ContinuousCollision.RoadHit hit = (ContinuousCollision.RoadHit)var9.next();
            return origin.add(dir.scale(hit.distance()));
         }
      }

      return this.pointing(x, y);
   }

   BlockPos presetBlock(double x, double y) {
      if (this.inView(x, y) && this.mc.level != null) {
         Camera view = this.mc.gameRenderer.getMainCamera();
         Vec3 origin = view.getPosition();
         Vec3 dir = view.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
         BlockHitResult hit = this.mc.level.clip(new ClipContext(origin, origin.add(dir.scale(510.0)), Block.OUTLINE, Fluid.NONE, this.camera));
         return hit.getType() == Type.BLOCK && this.mc.level.hasChunkAt(hit.getBlockPos()) ? hit.getBlockPos() : null;
      } else {
         return null;
      }
   }

   private Vec3 pointing(double x, double y) {
      Camera view = this.mc.gameRenderer.getMainCamera();
      Vec3 origin = view.getPosition();
      Vec3 dir = view.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
      BlockHitResult hit = this.mc.level.clip(new ClipContext(origin, origin.add(dir.scale(510.0)), Block.COLLIDER, Fluid.NONE, this.camera));
      double reach = hit.getType() == Type.BLOCK ? origin.distanceTo(hit.getLocation()) : 510.0;
      Vec3 deck = ContinuousCollision.pick(this.mc.level, origin, dir, reach);
      return deck != null ? deck : (hit.getType() == Type.BLOCK ? hit.getLocation() : null);
   }

   private Vec3 selectionCenter() {
      if (this.metro()) {
         return this.metroPanel.focus();
      } else {
         if (this.mode.equals("路内收费站")) {
            Point3 at = this.inlinePanel.focus();
            if (at != null) {
               return new Vec3(at.x(), at.y(), at.z());
            }
         }

         if (this.mode.equals("龙门架")) {
            Point3 at = this.gantryPanel.focus();
            if (at != null) {
               return new Vec3(at.x(), at.y(), at.z());
            }
         }

         if (this.selection.isEmpty()) {
            return null;
         } else {
            AABB bounds = null;

            for (UUID id : this.selection.keySet()) {
               CityEditor.Surface road = CityEditor.surface(id);
               if (road != null) {
                  for (RoadRibbon.Station station : road.ribbon().stations()) {
                     Point3 p = station.center();
                     AABB at = new AABB(p.x(), p.y(), p.z(), p.x(), p.y(), p.z());
                     bounds = bounds == null ? at : bounds.minmax(at);
                  }
               }
            }

            return bounds == null ? null : bounds.getCenter();
         }
      }
   }

   private void startOrbit() {
      this.orbitAnchor = this.selectionCenter();
      if (this.orbitAnchor == null) {
         this.orbitAnchor = this.pointing(this.width * 0.5, this.height * 0.5);
      }

      if (this.orbitAnchor == null) {
         this.orbitAnchor = this.pivot;
      }

      this.rotating = true;
   }

   private void orbit(double dx, double dy) {
      Quaterniond old = this.orientation();
      this.yaw += (float)dx * 0.35F;
      this.pitch = Mth.clamp(this.pitch + (float)dy * 0.35F, -5.0F, 90.0F);
      Quaterniond rotation = this.orientation().mul(old.conjugate());
      Vec3 delta = this.pivot.subtract(this.orbitAnchor);
      Vector3d offset = new Vector3d(delta.x, delta.y, delta.z).rotate(rotation);
      this.pivot = this.orbitAnchor.add(offset.x, offset.y, offset.z);
      this.updateCamera();
   }

   private Quaterniond orientation() {
      return new Quaterniond().rotationYXZ(Math.toRadians(-this.yaw), Math.toRadians(this.pitch), 0.0);
   }

   private void updateCamera() {
      Vec3 forward = Vec3.directionFromRotation(this.pitch, this.yaw);
      Vec3 p = this.pivot.subtract(forward.scale(this.zoom));
      this.camera.moveTo(p.x, p.y, p.z, this.yaw, this.pitch);
      this.camera.setOldPosAndRot();
   }

   void cameraChunksSent(UUID request, long center, int radius) {
      if (request.equals(this.viewRequest) && this.awaitingCameraChunks && center == this.sentCenter && radius >= 2 && radius <= Math.min(32, this.sentRadius)) {
         this.awaitingCameraChunks = false;
         ClientLevel level = this.mc.level;
         ViewArea area = this.mc.levelRenderer.viewArea;
         if (level != null && level == this.camera.level() && area != null) {
            level.queueLightUpdate(
               () -> {
                  if (this.mc.screen == this
                     && this.mc.level == level
                     && this.mc.levelRenderer.viewArea == area
                     && request.equals(this.viewRequest)
                     && this.camera.chunkPosition().toLong() == this.sentCenter
                     && (Integer)this.mc.options.renderDistance().get() == this.sentRadius) {
                     this.mc.levelRenderer.needsUpdate();
                  }
               }
            );
         }
      }
   }

   public void tick() {
      if (this.mc.player != null && this.mc.level == this.camera.level() && this.mc.player.isCreative()) {
         if (this.mode.equals("龙门架")) this.gantryPanel.syncList();
         if (this.parking() && this.parkingPanel.selected() && !this.waiting) {
            this.parkingPanel.advance();
         }

         ChunkPos pos = this.camera.chunkPosition();
         this.viewTicks++;
         if (this.historyJob != null && this.historyRequest == this.request && Util.getMillis() >= this.historyPollAfter) {
            CompoundTag packet = EditorNetwork.message("draftJob");
            packet.putString("Op", "list");
            packet.putUUID("JobId", this.historyJob);
            packet.putLong("Request", this.historyRequest);
            this.historyPollAfter = Util.getMillis() + 500L;
            EditorNetwork.send(packet);
         }

         if (this.awaitingDraftReview && this.viewTicks % 8 == 0) {
            this.awaitingDraftReview = false;
            this.requestDraftJob("list", 0);
         }

         if (this.viewTicks % 5 == 1) {
            int radius = (Integer)this.mc.options.renderDistance().get();
            int effective = this.mc.options.getEffectiveRenderDistance();
            boolean moved = pos.toLong() != this.sentCenter || effective != this.sentEffectiveRadius;
            if (moved || radius != this.sentRadius || this.viewTicks % 40 == 1) {
               this.sentRadius = radius;
               if (moved) {
                  this.sentCenter = pos.toLong();
                  this.sentEffectiveRadius = effective;
                  this.viewRequest = UUID.randomUUID();
                  this.awaitingCameraChunks = true;
               }

               CompoundTag packet = EditorNetwork.message("cameraView");
               packet.putLong("Center", this.sentCenter);
               packet.putInt("Radius", this.sentRadius);
               packet.putUUID("ViewRequest", this.viewRequest);
               EditorNetwork.send(packet);
            }
         }

         if (this.mode.equals("施工任务")) {
            this.jobPanel.tick();
         } else {
            this.freeRamp.tick();
            if (this.wasActive && !this.mc.isWindowActive()) {
               this.rising = false;
               this.leftShift = false;
               this.rightShift = false;
            }

            this.wasActive = this.mc.isWindowActive();
            if (!(this.getFocused() instanceof EditBox)) {
               Vec3 ahead = Vec3.directionFromRotation(0.0F, this.yaw);
               Vec3 right = new Vec3(-ahead.z, 0.0, ahead.x);
               double x = (this.down(68) ? 1 : 0) - (this.down(65) ? 1 : 0);
               double z = (this.down(87) ? 1 : 0) - (this.down(83) ? 1 : 0);
               double vertical = (this.rising ? 1 : 0) - (!this.leftShift && !this.rightShift ? 0 : 1);
               if (x != 0.0 || z != 0.0 || vertical != 0.0) {
                  double step = this.zoom * 0.025 * CAMERA_SPEEDS[cameraSpeed];
                  this.pivot = this.pivot.add(ahead.scale(z * step)).add(right.scale(x * step)).add(0.0, vertical * step, 0.0);
                  this.updateCamera();
               }
            }
         }
      } else {
         this.onClose();
      }
   }

   private boolean down(int key) {
      return InputConstants.isKeyDown(this.mc.getWindow().getWindow(), key);
   }

   private boolean cameraInView(double x, double y) {
      if (!this.snapPanel) {
         return this.inView(x, y);
      } else if (!this.helpPanel && !this.terrainDialog && !this.bridgePanel) {
         double u = x / this.scale();
         double v = y / this.scale();
         return u >= 0.0
            && u < this.canvasWidth()
            && v > 36.0
            && v < 459.0
            && (!(u >= this.right()) || !(u <= this.right() + 217) || !(v >= 48.0) || !(v <= 453.0));
      } else {
         return false;
      }
   }

   private boolean inView(double x, double y) {
      double u = x / this.scale();
      double v = y / this.scale();
      if (this.helpPanel || this.snapPanel) {
         return false;
      } else if (this.freeRamp.active()) {
         return v > 36.0
            && v < 459.0
            && (!(u >= 10.0) || !(u <= 177.0) || !(v >= 48.0) || !(v <= (this.freeRamp.selected >= 0 ? 336 : 176)))
            && (!(u >= this.right()) || !(v >= 48.0) || !(v <= this.rightPanelBottom))
            && (!(u >= this.noticeLeft) || !(u <= this.noticeRight) || !(v >= this.noticeTop) || !(v <= 453.0));
      } else if (this.metro() || this.zoning() || this.parking() || this.mode.equals("标线") || this.mode.equals("植树")) {
         return !this.terrainDialog
            && v > 36.0
            && v < 459.0
            && (!(u >= this.right()) || !(v >= 48.0) || !(v <= this.rightPanelBottom))
            && (!(u >= this.noticeLeft) || !(u <= this.noticeRight) || !(v >= this.noticeTop) || !(v <= 453.0));
      } else if (this.designScreen() && !this.terrainDialog) {
         return v > 36.0 && v < 459.0 && (!(u >= this.right()) || !(v >= 48.0) || !(v <= this.rightPanelBottom));
      } else if ((this.mode.equals("收费站") || this.mode.equals("路内收费站")) && !this.precise && !this.terrainDialog) {
         return v > 36.0
            && v < 458.0
            && (!(u >= 10.0) || !(u <= 177.0) || !(v >= 48.0) || !(v <= 238.0))
            && (!(u >= this.right()) || !(v >= 48.0) || !(v <= this.rightPanelBottom))
            && (!(u < 437.0) || !(v >= 395.0) || !(v <= 441.0))
            && (!this.mode.equals("路内收费站") || !(u >= 10.0) || !(u <= 199.0) || !(v >= 243.0) || !(v <= 293.0));
      } else if (this.mode.equals("独立转弯车道") || this.mode.equals("环岛")) {
         return v > 36.0
            && v < 458.0
            && (!(u >= 10.0) || !(u <= 177.0) || !(v >= 48.0) || !(v <= 148.0))
            && (!(u >= this.right()) || !(v >= 48.0) || !(v <= this.rightPanelBottom));
      } else if (this.editingDecor()) {
         return v > 36.0 && v < 459.0 && (!(u >= this.right()) || !(v >= 48.0) || !(v <= 258.0)) && (!(u < 402.0) || !(v >= 396.0) || !(v <= 446.0));
      } else if (this.editingFixture()) {
         return v > 36.0 && v < 459.0 && (!(u >= this.right()) || !(v >= 48.0) || !(v <= 357.0)) && (!(u < 352.0) || !(v >= 410.0) || !(v <= 446.0));
      } else if (this.mode.equals("龙门架")) {
         return v > 36.0
            && v < 459.0
            && (!(u >= 10.0) || !(u <= 177.0) || !(v >= 48.0) || !(v <= 397.0))
            && (!(u >= 10.0) || !(u <= 232.0) || !(v >= 398.0) || !(v <= 453.0))
            && (!(u >= this.right()) || !(u <= this.canvasWidth() - 10) || !(v >= 48.0) || !(v <= this.rightPanelBottom));
      } else {
         return this.mode.equals("路口信号")
            ? v > 36.0
               && v < 458.0
               && (!(u >= 10.0) || !(u <= 177.0) || !(v >= 48.0) || !(v <= 181.0))
               && (!(u >= this.right()) || !(v >= 48.0) || !(v <= this.rightPanelBottom))
            : !this.bridgePanel
               && !this.snapPanel
               && !this.precise
               && !this.naming
               && !this.terrainDialog
               && !this.mode.equals("施工任务")
               && !this.mode.equals("横截面")
               && !this.mode.equals("边界 / 地形")
               && v > 36.0
               && v < 458.0
               && (!(u >= 10.0) || !(u <= 177.0) || !(v >= 48.0) || !(v <= this.libraryBottom))
               && (!(u >= this.right()) || !(u <= this.canvasWidth() - 10) || !(v >= 48.0) || !(v <= this.rightPanelBottom))
               && (
                  !this.mode.equals("框选") && !this.mode.equals("节点")
                     || !this.catalog.isEmpty()
                     || !(u >= 10.0)
                     || !(u <= 177.0)
                     || !(v >= 183.0)
                     || !(v <= this.selectionPanelBottom)
               )
               && (!this.mode.equals("框选") || !this.speedPanel || !(u >= this.right()) || !(u <= this.canvasWidth() - 10) || !(v >= 48.0))
               && (!this.drawingHud() || !(u >= this.noticeLeft) || !(u <= this.noticeRight) || !(v >= this.noticeTop) || !(v <= 453.0));
      }
   }

   private boolean selectAt(double x, double y, boolean additive) {
      Camera cam = this.mc.gameRenderer.getMainCamera();
      Vec3 origin = cam.getPosition();
      Vec3 dir = cam.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
      double reach = 510.0;
      if (!this.xray) {
         BlockHitResult obstruction = this.mc.level.clip(new ClipContext(origin, origin.add(dir.scale(reach)), Block.COLLIDER, Fluid.NONE, this.camera));
         if (obstruction.getType() == Type.BLOCK) {
            reach = origin.distanceTo(obstruction.getLocation()) + 0.02;
         }
      }

      List<UUID> hits = ContinuousCollision.roadHits(this.mc.level, origin, dir, reach, this::eligible).stream().map(ContinuousCollision.RoadHit::id).toList();
      if (!additive) {
         this.selection.clear();
      }

      if (hits.isEmpty()) {
         this.previousHits = List.of();
         this.status = "光标处没有可选道路";
         return !this.selection.isEmpty();
      } else {
         this.hitIndex = hits.equals(this.previousHits) && Math.hypot(x - this.hitX, y - this.hitY) <= 3.0F * this.scale()
            ? (this.hitIndex + 1) % hits.size()
            : 0;
         this.previousHits = hits;
         this.hitX = x;
         this.hitY = y;
         UUID id = hits.get(this.hitIndex);
         if (this.mode.equals("自动立交")
            && !this.placeTemplate
            && !this.interchangeStyle.supportsSlowRoads(false)
            && NewRampPolicy.restricted(CityEditor.surface(id).segment().edge().profile())) {
            this.status = "含人行道或非机动车道的主路仅支持定向 T、定向 Y、菱形、涡轮和堆栈立交";
            return false;
         } else {
            if (!this.propertySelection(this.selection).containsKey(id)) {
               this.selection.put(id, CityEditor.surface(id).version());
            }

            if (this.mode.equals("框选") && this.containsRail()) {
               this.speedPanel = true;
               this.propertiesClosed = false;
            } else if (this.speedPanel) {
               this.readRoadProperties();
            }

            this.status = "已选 " + this.selection.size() + " 条道路 · 候选 " + (this.hitIndex + 1) + " / " + hits.size();
            return true;
         }
      }
   }

   private double referenceY() {
      if (this.fixedY != null) {
         return this.fixedY;
      } else {
         Point3 point = this.start == null ? this.hover : this.start;
         return point == null ? this.mc.player.getY() : point.y();
      }
   }

   private static Point3 atY(Point3 p, double y) {
      return p == null ? null : new Point3(p.x(), y, p.z());
   }

   private void toggleLevel() {
      if (!this.waiting) {
         if (this.levelLocked) {
            this.levelLocked = this.levelFromFirst = this.heightSnap = this.pickingHeight = false;
            this.fixedY = null;
            this.heightInput = null;
            this.invalidate();
            this.rebuild(this.end == null ? this.hover : this.end);
            if (this.end != null) {
               this.prepare();
            } else {
               this.status = "水平已关闭 · 后续落点跟随地形";
            }

            this.init();
         } else {
            this.levelLocked = true;
            if (this.start == null) {
               this.levelFromFirst = true;
               this.fixedY = null;
               this.heightInput = null;
               this.status = "点选起点，其余点将沿用起点标高";
               this.init();
            } else {
               this.applyHeight(this.start.y());
            }
         }
      }
   }

   private boolean cardinalDraft() {
      return this.cardinalStraight
         && !this.curved
         && !this.rampTool
         && !this.railMode
         && !this.constrainedParallel()
         && (this.mode.equals("绘制") || this.mode.equals("节点"));
   }

   private void alignCardinalDraft() {
      if (this.cardinalDraft() && this.start != null) {
         Point3 nextEnd = RoadSnapping.cardinal(this.end, this.start);
         Point3 nextHover = RoadSnapping.cardinal(this.hover, this.start);
         if (!Objects.equals(this.end, nextEnd)) {
            this.snapEnd = null;
         }

         if (!Objects.equals(this.hover, nextHover)) {
            this.snapHover = null;
         }

         this.end = nextEnd;
         this.hover = nextHover;
      }
   }

   private void toggleCardinalStraight() {
      if (!this.waiting && !this.curved) {
         this.cardinalStraight = !this.cardinalStraight;
         this.alignCardinalDraft();
         this.invalidate();
         this.rebuild(this.end == null ? this.hover : this.end);
         if (this.end != null) {
            this.prepare();
         } else {
            this.status = this.cardinalStraight ? "正方向校准已开启 · 直线沿正东 / 南 / 西 / 北，高度保持独立" : "正方向校准已关闭";
         }

         this.init();
      }
   }

   private Point3 cardinalPick(Point3 raw) {
      Point3 aimed = RoadSnapping.constrain(raw, this.start, this.snapStart, this.drawingSnapModes(), this.angleStep, this.gridStep, true);
      RoadSnapping.Hit hit = ContinuousCollision.snap(this.mc.level, aimed, this.snaps, 1.5, this::eligible);
      if (hit == null
         || !RoadSnapping.cardinalHit(hit.point(), this.start, aimed)
         || this.fixedY != null && !(Math.abs(hit.point().y() - this.fixedY) < 1.0E-6)) {
         return this.parkingSnap(this.fixedY == null ? aimed : atY(aimed, this.fixedY));
      } else {
         this.snapHover = hit;
         return hit.point();
      }
   }

   private void applyHeight(double y) {
      if (!this.waiting) {
         if (!Double.isFinite(y) || y < this.mc.level.getMinBuildHeight() || y >= this.mc.level.getMaxBuildHeight()) {
            this.status = "路面 Y 超出世界高度";
         } else if (this.lockedParallel()) {
            this.levelFromFirst = false;
            this.parallelY = y;
            this.fixedY = y;
            this.heightInput = Double.toString(y);
            if (this.heightSnap) {
               this.snapHeightInput = this.heightInput;
            }

            this.updateParallel(null);
            if (this.end != null) {
               this.prepare();
            }

            this.init();
         } else if (this.autoParallel()) {
            this.parallelY = y;
            this.fixedY = y;
            this.heightInput = Double.toString(y);
            if (this.heightSnap) {
               this.snapHeightInput = this.heightInput;
            }

            if (this.parallelRange != null) {
               this.parallelRange = new ParallelRoadGeometry.Range(this.parallelRange.from(), this.parallelRange.to(), this.parallelRange.lateral(), y);
            }

            this.invalidate();
            this.showParallelRange(this.end != null);
            if (this.end != null) {
               this.prepare();
            }

            this.init();
         } else {
            if (this.start != null && Math.abs(this.start.y() - y) > 1.0E-6) {
               this.startId = null;
               this.snapStart = null;
            }

            if (this.end != null && Math.abs(this.end.y() - y) > 1.0E-6) {
               this.snapEnd = null;
            }

            this.levelFromFirst = false;
            this.fixedY = y;
            this.heightInput = Double.toString(y);
            if (this.heightSnap) {
               this.snapHeightInput = this.heightInput;
            }

            if (this.lockedParallel()) {
               this.parallelY = y;
            }

            this.start = atY(this.start, y);
            this.end = atY(this.end, y);
            this.bend = atY(this.bend, y);
            this.hover = atY(this.hover, y);
            this.throughPoints.replaceAll(p -> atY(p, y));
            this.lastThroughSnap = null;
            this.snapHover = null;
            this.invalidate();
            this.rebuild(this.end == null ? this.hover : this.end);
            if (this.end != null) {
               this.prepare();
            } else {
               this.status = "已锁定整段路面 Y = " + this.heightInput;
            }

            this.init();
         }
      }
   }

   private EnumSet<RoadSnapping.Mode> drawingSnapModes() {
      EnumSet<RoadSnapping.Mode> values = EnumSet.copyOf(this.snaps);
      values.remove(RoadSnapping.Mode.GRID);
      values.remove(RoadSnapping.Mode.PARALLEL);
      return values;
   }

   private Point3 pick(double x, double y) {
      if (this.freeRamp.active()) {
         return this.freeRamp.pickPoint(x, y);
      } else {
         this.snapHover = null;
         if (this.autoParallel()) {
            if (!this.pickingParallel && !this.pickingHeight) {
               Point3 pointer = this.onPlane(x, y, this.parallelY);
               if (pointer == null) {
                  return null;
               } else if (this.start != null && this.end == null) {
                  ParallelRoadGeometry.Range range = this.activeParallelRange();
                  ParallelRoadGeometry.Projection at = ParallelRoadGeometry.project(this.parallelSources, pointer);
                  this.parallelRange = new ParallelRoadGeometry.Range(range.from(), at.position(), range.lateral(), range.y());
                  this.showParallelRange(false);
                  return ParallelRoadGeometry.point(this.parallelSources, at.position(), this.parallelRange.lateral(), this.parallelRange.y());
               } else {
                  return pointer;
               }
            } else {
               return null;
            }
         } else if (this.fixedY != null && !this.rampTool && !this.railMode && this.mode.equals("绘制")) {
            Point3 at = this.onPlane(x, y, this.fixedY);
            if (at == null) {
               return null;
            } else if (this.cardinalDraft() && this.start != null) {
               return this.cardinalPick(at);
            } else {
               RoadSnapping.Hit hit = ContinuousCollision.snap(this.mc.level, at, this.snaps, 1.5, this::eligible);
               if (hit != null && Math.abs(hit.point().y() - this.fixedY) < 1.0E-6) {
                  this.snapHover = hit;
                  return hit.point();
               } else {
                  return this.parkingSnap(
                     atY(RoadSnapping.constrain(at, this.start, this.snapStart, this.drawingSnapModes(), this.angleStep, this.gridStep), this.fixedY)
                  );
               }
            }
         } else {
            Camera cam = this.mc.gameRenderer.getMainCamera();
            Vec3 origin = cam.getPosition();
            Vec3 dir = cam.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
            BlockHitResult hit = this.mc.level.clip(new ClipContext(origin, origin.add(dir.scale(510.0)), Block.COLLIDER, Fluid.NONE, this.camera));
            double reach = hit.getType() == Type.BLOCK ? origin.distanceTo(hit.getLocation()) : 510.0;
            Vec3 deck;
            if (this.layerLocked) {
               List<ContinuousCollision.RoadHit> hits = ContinuousCollision.roadHits(this.mc.level, origin, dir, this.xray ? 510.0 : reach, this::eligible);
               deck = hits.isEmpty() ? null : origin.add(dir.scale(hits.get(0).distance()));
            } else {
               deck = ContinuousCollision.pick(this.mc.level, origin, dir, reach);
            }

            if (deck != null || hit.getType() == Type.BLOCK && hit.getDirection() == Direction.UP) {
               Vec3 p = deck == null ? hit.getLocation() : deck;
               Point3 raw = new Point3(p.x, Math.rint(p.y * 4096.0) / 4096.0 + this.relativeHeight, p.z);
               if ((this.mode.equals("绘制") || this.mode.equals("收费站")) && !this.railMode) {
                  if (this.cardinalDraft() && this.start != null) {
                     return this.cardinalPick(raw);
                  } else {
                     this.snapHover = ContinuousCollision.snap(this.mc.level, raw, this.snaps, 1.5, this::eligible);
                     return this.snapHover != null
                        ? this.snapHover.point()
                        : this.parkingSnap(RoadSnapping.constrain(raw, this.start, this.snapStart, this.drawingSnapModes(), this.angleStep, this.gridStep));
                  }
               } else {
                  return raw;
               }
            } else {
               return null;
            }
         }
      }
   }

   private boolean parkingEdge() {
      return this.mode.equals("绘制")
         && !this.railMode
         && !this.rampTool
         && !this.freeDrawing
         && !this.circular
         && !this.constrainedParallel()
         && this.snaps.contains(RoadSnapping.Mode.EDGE)
         && (this.structure == RoadGraph.Structure.AUTO || this.structure == RoadGraph.Structure.GROUND);
   }

   private Point3 parkingSnap(Point3 at) {
      return this.parkingEdge() ? RoadAccess.snap(this.mc.level, at, this.draftProfile(), this.handle == 0 ? this.end : this.start) : at;
   }

   private RoadCurve curve(Point3 last) {
      RoadCurve c = this.unseatedCurve(last);
      return this.parkingEdge() ? RoadAccess.land(this.mc.level, c, this.draftProfile()) : c;
   }

   private RoadCurve unseatedCurve(Point3 last) {
      if (this.curved && this.bend != null) {
         Point3 out = this.start.mix(this.bend, 0.6666666666666666);
         Point3 in = last.mix(this.bend, 0.6666666666666666);
         if (this.snaps.contains(RoadSnapping.Mode.TANGENT)) {
            if (this.snapStart != null) {
               out = RoadSnapping.align(this.start, out, this.snapStart.tangent());
            }

            RoadSnapping.Hit target = this.end != null ? this.snapEnd : this.snapHover;
            if (target != null) {
               in = RoadSnapping.align(last, in, target.tangent());
            }
         }

         return new RoadCurve(this.start, out, in, last);
      } else {
         return RoadCurve.line(this.start, last);
      }
   }

   private void writePath(CompoundTag t) {
      if (this.constrainedParallel()) {
         if (this.autoParallel() && this.activeParallelRange() == null) {
            throw new IllegalArgumentException("请先设置平行道路起点");
         } else {
            t.putUUID("ParallelRoad", this.parallelRoad);
            t.putDouble("ParallelDistance", this.autoParallel() ? Math.abs(this.parallelRange.lateral()) : this.parallelDistance);
            t.putInt("ParallelSide", this.autoParallel() ? (this.parallelRange.lateral() < 0.0 ? -1 : 1) : this.parallelSide);
            t.putDouble("ParallelY", this.start.y());
            if (this.autoParallel()) {
               t.putDouble("ParallelFrom", this.parallelRange.from());
               t.putDouble("ParallelTo", this.parallelRange.to());
            }

            ListTag versions = new ListTag();
            this.parallelVersions.forEach((id, version) -> {
               CompoundTag row = new CompoundTag();
               row.putUUID("Id", id);
               row.putLong("Version", version);
               versions.add(row);
            });
            t.put("ParallelReferences", versions);
         }
      } else {
         if (this.circular && this.bend != null) {
            t.put("ArcThrough", GraphStorage.point(this.bend));
         }

         if (this.freeDrawing) {
            ListTag list = new ListTag();

            for (Point3 point : this.throughPoints) {
               list.add(GraphStorage.point(point));
            }

            t.put("Via", list);
         }
      }
   }

   private List<Point3> draftHandles() {
      if (this.freeRamp.active()) {
         return List.of();
      } else {
         ArrayList<Point3> result = new ArrayList<>(3 + this.throughPoints.size());
         Collections.addAll(result, this.start, this.bend, this.end);
         result.addAll(this.throughPoints);
         return result;
      }
   }

   private void finishThrough() {
      if (this.throughPoints.isEmpty()) {
         this.status = "先点击至少一个终点";
      } else {
         this.end = this.throughPoints.remove(this.throughPoints.size() - 1);
         this.snapEnd = this.lastThroughSnap;
         this.rebuild(this.end);
         this.prepare();
      }
   }

   private List<RoadCurve> authoredCurves(Point3 last) {
      if (this.constrainedParallel() && !this.parallelCurves.isEmpty()) {
         return this.parallelCurves;
      } else if (this.freeDrawing) {
         List<Point3> via = this.throughPoints;
         if (this.end == null && !via.isEmpty() && via.get(via.size() - 1).distance(last) < 0.001) {
            via = via.subList(0, via.size() - 1);
         }

         return ThroughRoute.curves(this.start, via, last);
      } else {
         return this.circular && this.bend != null ? CircularRoute.through(this.start, this.bend, last) : List.of(this.curve(last));
      }
   }

   private DrawnAccessDraft.Contact accessContact(RoadSnapping.Hit hit) {
      if (hit != null && hit.road() != null) {
         CityEditor.Surface surface = CityEditor.surface(hit.road());
         if (surface == null) return null;
         Set<UUID> incident = hit.node() == null ? Set.of() : ContinuousCollision.incidentRoads(this.mc.level, hit.node());
         DrawnAccessDraft.Contact contact = new DrawnAccessDraft.Contact(hit, surface.segment(), incident.size());
         if (DrawnAccessDraft.workCut(contact)) {
            // A former cut may now be joined to a different authored road.
            for (UUID id : incident) {
               CityEditor.Surface sibling = CityEditor.surface(id);
               if (sibling == null || !sibling.segment().edge().alignment().equals(surface.segment().edge().alignment())) return null;
            }
         }
         return contact;
      } else {
         return null;
      }
   }

   private DrawnAccessDraft.Match matchAccess(Point3 last) {
      if (this.mode.equals("绘制") && !this.rampTool && !this.railMode && this.start != null && last != null) {
         DrawnAccessDraft.Match match = DrawnAccessDraft.match(
            this.draftProfile(),
            this.authoredCurves(last),
            this.accessContact(this.snapStart),
            this.accessContact(this.end == null ? this.snapHover : this.snapEnd),
            this.accessGroundFlow
         );
         if (this.levelLocked && match != null) {
            throw new IllegalArgumentException("水平已锁定起点标高；连接不同标高的地面道路前请关闭水平");
         } else {
            if (match != null && this.cardinalDraft()) {
               Point3 anchor = match.targetAtStart() ? this.start : last;
               if (!RoadSnapping.cardinal(match.landing(), anchor).equals(match.landing())) {
                  throw new IllegalArgumentException("接入落点偏离正方向，请移动端点或关闭正方向校准");
               }
            }

            return match;
         }
      } else {
         return null;
      }
   }

   private void cycleAccessDirection() {
      if (!this.waiting && this.accessDraft != null) {
         List<LaneTapers.Lane> lanes = LaneTapers.lanes(this.accessDraft.host().edge().profile());
         ArrayList<CrossSection.Flow> choices = new ArrayList<>();
         choices.add(CrossSection.Flow.NONE);

         for (CrossSection.Flow flow : List.of(CrossSection.Flow.FORWARD, CrossSection.Flow.REVERSE)) {
            if (lanes.stream().anyMatch(l -> l.flow().permits(flow))) {
               choices.add(flow);
            }
         }

         this.accessGroundFlow = choices.get((choices.indexOf(this.accessGroundFlow) + 1) % choices.size());
         this.invalidate();
         this.rebuild(this.end == null ? this.hover : this.end);
         if (this.end != null) {
            this.prepare();
         }

         this.init();
      }
   }

   private void rebuild(Point3 last) {
      this.parkingMouth = false;
      if (this.freeRamp.active()) {
         this.freeRamp.changed(false);
      } else {
         this.draft = null;
         this.tollDraft = List.of();
         this.accessDraft = null;
         if (this.levelLocked && this.start != null && !this.rampTool && !this.railMode && this.mode.equals("绘制")) {
            double y = this.start.y();
            this.fixedY = y;
            this.heightInput = Double.toString(y);
            if (this.heightSnap) {
               this.snapHeightInput = this.heightInput;
            }

            this.levelFromFirst = false;
            if (this.end != null && Math.abs(this.end.y() - y) > 1.0E-6) {
               this.snapEnd = null;
            }

            if (this.hover != null && Math.abs(this.hover.y() - y) > 1.0E-6) {
               this.snapHover = null;
            }

            if (this.throughPoints.stream().anyMatch(p -> Math.abs(p.y() - y) > 1.0E-6)) {
               this.lastThroughSnap = null;
            }

            this.end = atY(this.end, y);
            this.bend = atY(this.bend, y);
            this.hover = atY(this.hover, y);
            last = atY(last, y);
            this.throughPoints.replaceAll(p -> atY(p, y));
         }

         if (this.start != null && last != null && !(this.start.distance(last) < 1.0E-7)) {
            try {
               if (this.mode.equals("收费站")) {
                  RoadCurve axis = RoadCurve.line(this.start, last);
                  this.draft = RoadRibbon.of(axis);
                  RoadGraph.Node a = new RoadGraph.Node(this.draftId, this.start);
                  RoadGraph.Node b = new RoadGraph.Node(UUID.randomUUID(), last);
                  RoadGraph.Edge edge = new RoadGraph.Edge(
                     this.draftId,
                     this.mc.player.getUUID(),
                     a.id(),
                     b.id(),
                     axis.out(),
                     axis.in(),
                     this.profile,
                     Double.parseDouble(this.clearance),
                     this.structure
                  );
                  List<RoadGraph.Segment> station = TollStation.plan(new RoadGraph.Segment(a, b, edge), this.tollPanel.config());
                  this.tollDraft = station.stream().map(s -> {
                     RoadRibbon ribbon = s.ribbon();
                     return new EditorScreen.TollDraft(ribbon, s.edge().profile(), RoadPaint.strips(s, ribbon, ribbon));
                  }).toList();
               } else {
                  DrawnAccessDraft.Match access = this.matchAccess(last);
                  this.accessDraft = access;
                  if (access != null) {
                     this.drawingProfile = access.profile();
                  }

                  if (access != null && this.end != null) {
                     if (access.targetAtStart()) {
                        this.end = access.landing();
                        last = this.end;
                     } else {
                        this.start = access.landing();
                        this.startId = null;
                     }
                  }

                  List<RoadCurve> curves = access == null ? this.authoredCurves(last) : access.curves();
                  if (access == null && this.parkingEdge() && curves.size() == 1) {
                     boolean a = RoadAccess.onRim(this.mc.level, this.start, this.draftProfile());
                     boolean b = RoadAccess.onRim(this.mc.level, last, this.draftProfile());
                     this.parkingMouth = a || b;
                     this.draft = RoadRibbon.of(curves.get(0), a, b);
                  } else {
                     this.draft = CircularRoute.ribbon(curves);
                  }
               }
            } catch (IllegalArgumentException var7) {
               this.status = var7.getMessage();
            }
         }
      }
   }

   private void invalidate() {
      this.invalidate(false);
   }

   private void invalidate(boolean keepNodeEdits) {
      // Discarding a ring preview invalidates the outstanding PLAN poll.
      // Its stale reply cannot release the UI. A confirmed build already has
      // a REVIEW payload and must stay locked until the submit reply.
      if (this.waiting && this.mode.equals("环岛") && this.queuedDraft != null && this.terrainPreview == null) {
         this.waiting = false;
      }
      this.historyJob = null;
      this.historyRequest = -1L;
      if (!keepNodeEdits) {
         this.nodeEdits.clear();
      }

      this.previewTransfer.reset();
      this.reviewingSlip = false;
      this.accessPreview = false;
      this.drawingJobPreview = false;
      this.drawingPreviewId = null;
      this.cancelTemplatePreview();
      this.slopeWarnings.clear();
      UUID nodeDraft = this.nodeReview.abandon();
      if ((this.inspectionRequested || this.inspection != null || this.batchToken != null || nodeDraft != null) && this.mc.getConnection() != null) {
         CompoundTag cancel = EditorNetwork.message("cancel");
         if (nodeDraft != null) {
            cancel.putUUID("NodeDraft", nodeDraft);
         }

         EditorNetwork.send(cancel);
      }

      this.inspectionRequested = false;
      this.templateDragAnchor = null;
      this.templateShift = Vec3.ZERO;
      this.inspection = null;
      this.inspectionClear = false;
      this.issues.clear();
      this.reasons.clear();
      this.issueIndex = 0;
      this.boundaryPanel.clearMap();
      this.interchangePreview.forEach(CityEditor::release);
      this.interchangePreview.clear();
      if (this.interchangePreviewIndex != null) {
         this.interchangePreviewIndex.close();
      }

      this.interchangePreviewIndex = null;
      this.interchangePreviewHubs.clear();
      this.planPorts = this.planArmEnds = List.of();
      this.pairLabels = List.of();
      this.ringImpact.clear();
      this.token = null;
      this.batchToken = null;
      this.conflictAt = null;
      this.terrainPreview = null;
      this.queuedDraft = null;
      this.awaitingDraftReview = false;
      this.crossingPreview.clear();
      this.socketPreview.clear();
      this.clearLanePreview();
      this.removalPreview.clear();
      this.railPreviewParts = List.of();
      this.staged.values().forEach(CityEditor::release);
      this.staged.clear();
      this.stagedFixtures.clear();
      this.terrainDialog = false;
      this.nextRequest();
   }

   private void reset() {
      this.accessDraft = null;
      this.accessGroundFlow = CrossSection.Flow.NONE;
      this.freeRamp.reset();
      this.parallelPlacement = this.lockedParallel();
      this.parallelDragging = false;
      this.parallelCurves = List.of();
      this.parallelRange = null;
      this.drawingJobPreview = false;
      this.selectedDecor.clear();
      this.levelFromFirst = this.levelLocked;
      if (this.levelLocked) {
         this.fixedY = null;
         this.heightInput = null;
      }

      this.handle = -1;
      this.tollDraft = List.of();
      this.throughPoints.clear();
      this.lastThroughSnap = null;
      this.freeDrawing = false;
      this.throughClick = 0L;
      this.start = null;
      this.startId = null;
      this.snapStart = null;
      this.snapEnd = null;
      this.snapHover = null;
      this.draftId = UUID.randomUUID();
      this.bend = null;
      this.end = null;
      this.hover = null;
      this.railStart = null;
      this.railEnd = null;
      this.railPairs.clear();
      this.railPreviewParts = List.of();
      this.extraRailPreviews.clear();
      this.draft = null;
      this.drawingProfile = null;
      this.invalidate();
      this.status = this.rampTool ? "点选起点：道路车道、匝道、开放端口或空地" : "点击地面放置起点";
   }

   private void prepare() {
      this.prepare(false);
   }

   private void prepare(boolean manualQueue) {
      if (this.freeRamp.active()) {
         this.freeRamp.prepare();
      } else {
         if (!this.constrainedParallel()) {
            this.alignCardinalDraft();
         }

         this.invalidate();
         this.waiting = false;
         if (this.start != null && this.end != null) {
            try {
               double h = Double.parseDouble(this.railMode ? this.railClearance : this.clearance);
               if (!Double.isFinite(h) || h <= 0.0) {
                  throw new NumberFormatException();
               }

               if (this.railMode) {
                  if (this.railStart != null && this.railEnd != null) {
                     CompoundTag r = EditorNetwork.message("railPrepare");
                     r.putLong("From", this.railStart.asLong());
                     r.putLong("To", this.railEnd.asLong());
                     long[] pairs = new long[this.railPairs.size() * 2];
                     int i = 0;

                     for (RailSelection.Pair pair : this.railPairs) {
                        pairs[i++] = pair.from().asLong();
                        pairs[i++] = pair.to().asLong();
                     }

                     r.putIntArray("CreateAxes", this.railPairs.stream().mapToInt(RailSelection.Pair::createAxis).toArray());
                     r.putBoolean("Embankment", this.railEmbankment);
                     r.putLongArray("TrackPairs", pairs);
                     r.putDouble("BedWidth", Double.parseDouble(this.bedWidth));
                     r.putString("Structure", this.railStructure.name());
                     r.put(
                        "Fittings",
                        GraphStorage.fittings(
                           new RailFittings(
                              this.leftFence,
                              this.rightFence,
                              this.wire,
                              Double.parseDouble(this.poleSpacing),
                              Double.parseDouble(this.wireHeight),
                              this.poleLeft,
                              this.meshFence ? RailFittings.Fence.MESH : RailFittings.Fence.CONCRETE
                           )
                        )
                     );
                     this.writeTerrain(r);
                     r.putLong("Request", this.request);
                     r.putDouble("Clearance", h);
                     EditorNetwork.send(r);
                     this.status = "读取轨道曲线";
                     return;
                  }

                  return;
               }

               this.rebuild(this.end);
               DrawnAccessDraft.Match access = this.matchAccess(this.end);
               this.accessPreview = access != null;
               RoadCurve curve = this.curve(this.end);
               CompoundTag t = EditorNetwork.message(this.accessPreview ? "batchPrepare" : "prepare");
               t.putUUID("DraftId", this.draftId);
               if (manualQueue) {
                  t.putBoolean("ManualQueue", true);
               }

               this.writePath(t);
               t.put("Start", GraphStorage.point(this.start));
               t.put("End", GraphStorage.point(this.end));
               t.put("Out", GraphStorage.point(curve.out()));
               t.put("In", GraphStorage.point(curve.in()));
               t.putDouble("Clearance", h);
               t.putLong("Request", this.request);
               if (this.mode.equals("收费站")) {
                  t.put("Toll", GraphStorage.toll(this.tollPanel.config()));
               }

               GraphStorage.writeProfile(t, this.draftProfile());
               t.putString("Structure", this.structure.name());
               this.writeTerrain(t);
               // The ground mouth needs its own socket, even if its position
               // coincides with a construction cut. Only share the elevated
               // or tunnel endpoint, never the receiving road's node ID.
               if (this.startId != null && (access == null || access.targetAtStart())) {
                  t.putUUID("From", this.startId);
               }

               if (this.snapEnd != null && this.snapEnd.node() != null && (access == null || !access.targetAtStart())) {
                  t.putUUID("To", this.snapEnd.node());
               }

               this.writePick(t, "StartPick", this.snapStart);
               this.writePick(t, "EndPick", this.snapEnd);
               if (access != null) {
                  CityEditor.Surface host = CityEditor.surface(access.host().edge().id());
                  CityEditor.Surface target = CityEditor.surface(access.target().edge().id());
                  if (host == null || target == null) {
                     throw new IllegalArgumentException("连接道路已变化，请重新吸附");
                  }

                  t.putString("Op", "drawnAccess");
                  t.putUUID("Host", host.segment().edge().id());
                  t.putLong("HostVersion", host.version());
                  t.putDouble("Station", access.station());
                  t.putUUID("Target", target.segment().edge().id());
                  t.putLong("TargetVersion", target.version());
                  t.putUUID("Endpoint", access.endpoint());
                  t.putString("GroundFlow", this.accessGroundFlow.name());
               } else {
                  this.writeOneSide(t);
               }

               EditorNetwork.send(t);
               this.status = this.accessPreview ? "正在预览地面道路与高架 / 地道连接" : "正在校验地面和净空";
            } catch (IllegalArgumentException var9) {
               this.status = var9 instanceof NumberFormatException ? "请输入有效的距离（米）" : var9.getMessage();
            }
         }
      }
   }

   private void writeOneSide(CompoundTag tag) {
      if (this.oneSideContact && this.draftProfile().roadClass() == CrossSection.RoadClass.ORDINARY && !this.railMode && !this.mode.equals("收费站")) {
         tag.putBoolean("OneSideContact", true);
      }
   }

   private void writeTerrain(CompoundTag tag) {
      tag.putBoolean("TerrainWork", this.terrainWork);
      tag.put("LeftBoundary", GraphStorage.policy(this.leftBoundary));
      tag.put("RightBoundary", GraphStorage.policy(this.rightBoundary));
   }

   private void writePick(CompoundTag tag, String key, RoadSnapping.Hit hit) {
      if (hit != null && hit.road() != null && (hit.mode() == RoadSnapping.Mode.EDGE || hit.mode() == RoadSnapping.Mode.LANE)) {
         CityEditor.Surface surface = CityEditor.surface(hit.road());
         if (surface != null) {
            List<LaneTapers.Lane> lanes = LaneTapers.lanes(surface.segment().edge().profile());
            if (!lanes.isEmpty() && (hit.side() != 0 || !lanes.stream().noneMatch(l -> l.id().equals(hit.band())))) {
               tag.put(key, GraphStorage.choice(new LaneJunctions.Choice(hit.road(), hit.band(), hit.side(), surface.version())));
            }
         }
      }
   }

   private void requestDraftJob(String action, int page) {
      CompoundTag msg = EditorNetwork.message("draftJob");
      msg.putString("Op", action);
      msg.putUUID("JobId", this.queuedDraft);
      msg.putInt("Page", page);
      if (this.mode.equals("环岛")) {
         msg.putBoolean("RingPreview", true);
      }

      if (this.reviewingSlip) {
         msg.putBoolean("SlipPreview", true);
      }

      if (this.accessPreview) {
         msg.putBoolean("DrawnAccessPreview", true);
      }

      if (this.rampTool) {
         msg.putBoolean("RampPreview", true);
      }

      if (this.nodeReview.active()) {
         msg.putBoolean("NodePreview", true);
      }

      if (this.drawingJobPreview) {
         msg.putBoolean("DrawingPreview", true);
      }

      if (this.mode.equals("路内收费站")) {
         msg.putBoolean("TollPreview", true);
      }

      msg.putBoolean("Details", true);
      msg.putLong("Request", this.request);
      EditorNetwork.send(msg);
   }

   private void receiveDraftJob(CompoundTag t) {
      this.waiting = false;
      this.awaitingDraftReview = false;
      if (!t.getBoolean("Error") && !t.getBoolean("Paused")) {
         this.readDrawingPreview(t);
      }

      if (!t.getBoolean("Error") && !t.getBoolean("Paused")) {
         String var2 = t.getString("Phase");
         switch (var2) {
            case "PLAN":
               this.awaitingDraftReview = true;
               this.waiting = !this.reviewingSlip && !this.nodeReview.active() && !this.rampTool && !this.drawingJobPreview && !this.mode.equals("路内收费站");
               this.status = t.contains("TotalUnits")
                  ? "正在校验地形 " + t.getInt("PlannedUnits") + "/" + t.getInt("TotalUnits") + " 段"
                  : "正在规划 " + t.getInt("Planned") + "/" + t.getInt("Total") + " 段";
               break;
            case "REVIEW":
               if (t.getBoolean("PageOnly") && !this.terrainDialog) {
                  return;
               }

               this.terrainPreview = t;
               if (this.nodeReview.active()) {
                  this.nodeReview.ready(t.getLong("Request"));
                  this.readLanePreview(t);
                  this.status = "整批节点预览已就绪 · Enter 确认整批，Esc 取消整批";
               } else if (this.mode.equals("环岛")) {
                  this.readLanePreview(t);
                  this.status = this.lanePreviewRoads.isEmpty() ? "环岛预览缺失，请重新预览" : "环岛预览已就绪，可确认建造";
               } else if (this.reviewingSlip) {
                  this.reviewingSlip = false;
                  this.readLanePreview(t);
                  this.status = this.mode.equals("逐车道连接图") ? "路口预览已就绪，可确认保存" : "影响范围已算出，可确认转弯车道";
               } else if (this.accessPreview) {
                  this.readLanePreview(t);
                  if (!this.lanePreviewRoads.isEmpty()) {
                     this.draft = null;
                  }

                  this.status = "连接预览已就绪 · 自动调整地面车道，可确认建造";
               } else if (this.rampTool) {
                  this.readLanePreview(t);
                  if (!this.lanePreviewRoads.isEmpty()) {
                     this.draft = null;
                  }

                  this.terrainDialog = false;
                  this.status = "自由匝道预览已就绪 · Enter 确认建造";
               } else if (this.drawingJobPreview) {
                  this.terrainDialog = false;
                  this.status = this.mode.equals("收费站") ? "收费站完整预览已就绪 · 确认建造" : "道路与路口完整预览已就绪 · 确认建造";
               } else if (this.mode.equals("路内收费站")) {
                  this.readLanePreview(t);
                  this.terrainDialog = false;
                  this.status = "收费站预览已就绪 · 确认变更";
               } else {
                  this.terrainDialog = true;
               }
               break;
            case "BUILD":
            case "DONE":
               this.nodeReview.complete(t.getLong("Request"));
               if ((this.mode.equals("独立转弯车道") || this.mode.equals("环岛")) && this.junctionChild) {
                  this.backToJunction();
               } else if (this.mode.equals("独立转弯车道")) {
                  this.selection.clear();
                  this.mode = "路口";
               } else if (this.mode.equals("路内收费站")) {
                  this.selection.clear();
                  this.mode = "设施";
               }

               this.reset();
               this.status = "已提交后台施工";
               break;
            default:
               this.terrainDialog = false;
               this.queuedDraft = null;
               this.reviewingSlip = false;
               this.status = "施工任务已结束，请重新预览";
         }
      } else {
         this.nodeReview.failed(t.getLong("Request"));
         this.terrainDialog = false;
         if (this.mode.equals("路内收费站") || this.mode.equals("环岛")) {
            this.queuedDraft = null;
            this.batchToken = null;
         }

         if (this.mode.equals("独立转弯车道") || this.mode.equals("逐车道连接图")) {
            this.reviewingSlip = false;
            this.queuedDraft = null;
            this.slipError = this.mode.equals("独立转弯车道");
         }

         this.status = t.getString(t.getBoolean("Error") ? "Text" : "ErrorText");
      }

      if (!this.precise) {
         this.init();
      }
   }

   private void readDrawingPreview(CompoundTag tag) {
      if (tag.getBoolean("DrawingPreview") || this.drawingJobPreview) {
         this.drawingJobPreview = true;
         UUID previewId = tag.hasUUID("DrawingPreviewId") ? tag.getUUID("DrawingPreviewId") : null;
         if (previewId == null || !previewId.equals(this.drawingPreviewId)) {
            this.drawingPreviewId = previewId;
            this.readLanePreview(tag);
            if (tag.contains("Crossings")) {
               this.crossingPreview = tag.getList("Crossings", 10);
            }

            if (tag.contains("LaneSockets")) {
               this.socketPreview = tag.getList("LaneSockets", 10);
            }

            if (tag.contains("Removal")) {
               this.removalPreview.clear();

               for (Tag item : tag.getList("Removal", 10)) {
                  this.removalPreview.add(((CompoundTag)item).getUUID("Id"));
               }
            }

            if (!this.lanePreviewRoads.isEmpty()) {
               this.draft = null;
            }
         }
      }
   }

   private void clearLanePreview() {
      for (Entry<UUID, CityEditor.Surface> entry : this.lanePreviewRoads.entrySet()) {
         if (entry.getValue() != CityEditor.surface(entry.getKey()) && entry.getValue() != this.staged.get(entry.getKey())) {
            CityEditor.release(entry.getValue());
         }
      }

      this.lanePreviewRoads.clear();
      if (this.lanePreviewIndex != null) {
         this.lanePreviewIndex.close();
      }

      this.lanePreviewIndex = null;
   }

   private void readLanePreview(CompoundTag t) {
      if (!this.freeRamp.applyingPreparedPreview) {
         if (t.contains("LanePreviewRoads")) {
            this.clearLanePreview();
            this.lanePreviewIndex = new SpatialRoads();
            LinkedHashMap<UUID, RoadGraph.Segment> roads = new LinkedHashMap<>();

            for (Tag item : t.getList("LanePreviewContext", 10)) {
               RoadGraph.Segment road = GraphStorage.readSegment((CompoundTag)item);
               roads.put(road.edge().id(), road);
            }

            for (Tag item : t.getList("LanePreviewRoads", 10)) {
               RoadGraph.Segment s = GraphStorage.readSegment((CompoundTag)item);
               roads.put(s.edge().id(), s);
               CityEditor.Surface preview = new CityEditor.Surface(s, s.ribbon(), 0L);
               preview.serverPreview = true;
               this.lanePreviewRoads.put(s.edge().id(), preview);
            }

            this.lanePreviewIndex.installAll(roads.values());
         }
      }
   }

   private void readStagedPreview(CompoundTag tag) {
      if (!this.freeRamp.applyingPreparedPreview) {
         if (tag.contains("PreviewSegments")) {
            for (Tag entry : tag.getList("PreviewSegments", 10)) {
               RoadGraph.Segment road = GraphStorage.readSegment((CompoundTag)entry);
               RoadRibbon path = road.ribbon();
               CityEditor.release(this.staged.put(road.edge().id(), new CityEditor.Surface(road, path, 0L)));
               this.stagedFixtures.put(road.edge().id(), RoadFixtures.generate(road, path));
            }
         }
      }
   }

   void receive(CompoundTag t) {
      if (t.contains("PreviewPart")) {
         if (t.getLong("Request") == this.request) {
            CompoundTag complete;
            try {
               complete = this.previewTransfer.receive(t);
            } catch (IllegalArgumentException var8) {
               this.waiting = this.reviewingSlip = this.awaitingDraftReview = false;
               this.queuedDraft = this.batchToken = this.token = null;
               this.slipError = true;
               this.status = var8.getMessage();
               this.init();
               return;
            }

            if (complete != null) {
               this.receive(complete);
            }
         }
      } else if (!this.receiveHistoryJob(t)) {
         if (!this.freeRamp.active() || !this.freeRamp.stageServerPreview(t)) {
            if (!this.freeRamp.active() || !this.freeRamp.receiveJob(t)) {
               if (t.contains("ConflictAt") && (t.getLong("Request") == this.request || t.getBoolean("JobReply") && this.mode.equals("施工任务"))) {
                  this.conflictAt = GraphStorage.point(t.getCompound("ConflictAt"));
               }

               if (t.getBoolean("Queued")) {
                  if (t.getLong("Request") == this.request) {
                     this.waiting = false;
                     if (this.mode.equals("施工任务")) {
                        this.jobPanel.show(t);
                     } else if (t.getBoolean("StartRequested")) {
                        this.nodeReview.complete(t.getLong("Request"));
                        this.reset();
                        if (this.mode.equals("自动立交")) {
                           this.templateCenter = null;
                           this.selection.clear();
                           this.resetPairs();
                        }

                        String var13 = t.getString("Phase");

                        this.status = switch (var13) {
                           case "BUILD" -> "已开始施工 · 进度可在施工任务中查看";
                           case "DONE" -> "施工完成";
                           case "REVIEW" -> "地形变更待确认 · 请在施工任务中查看";
                           default -> "已提交后台施工 · 进度可在施工任务中查看";
                        };
                     } else {
                        if (this.nodeReview.active() && t.hasUUID("JobId")) {
                           this.nodeReview.queued(t.getLong("Request"), t.getUUID("JobId"));
                           this.queuedDraft = this.nodeReview.job();
                           this.awaitingDraftReview = this.queuedDraft != null;
                           this.status = "正在后台校验整批节点 · 可继续拖动，Esc 取消整批";
                           this.init();
                           return;
                        }

                        if (this.mode.equals("环岛") && t.hasUUID("JobId")) {
                           this.queuedDraft = t.getUUID("JobId");
                           this.awaitingDraftReview = true;
                           this.waiting = true;
                           if (t.contains("RingImpact")) this.ringImpact.read(t);
                           this.status = "正在预检环岛及中心植被";
                           this.init();
                           return;
                        }
                        this.reviewingSlip = (this.mode.equals("独立转弯车道") || this.mode.equals("逐车道连接图")) && t.hasUUID("JobId");
                        this.queuedDraft = (this.end != null || this.mode.equals("路内收费站") || this.reviewingSlip) && t.hasUUID("JobId")
                           ? t.getUUID("JobId")
                           : null;
                        if (this.accessPreview && this.queuedDraft != null) {
                           this.awaitingDraftReview = true;
                           this.waiting = true;
                           this.status = "正在规划地面道路连接";
                           this.init();
                           return;
                        }

                        if (this.rampTool && this.queuedDraft != null) {
                           this.awaitingDraftReview = true;
                           this.waiting = false;
                           this.status = "正在生成匝道预览 · 可继续调整连接方式和控制点";
                           this.init();
                           return;
                        }

                        if (this.reviewingSlip) {
                           this.awaitingDraftReview = true;
                           this.status = this.mode.equals("逐车道连接图") ? "后台正在重绘路口" : "后台正在计算转弯车道影响范围";
                           this.init();
                           return;
                        }

                        if (this.queuedDraft != null && (this.mode.equals("绘制") || this.mode.equals("收费站")) && !this.railMode) {
                           this.drawingJobPreview = true;
                           this.awaitingDraftReview = true;
                           this.readDrawingPreview(t);
                           this.status = this.mode.equals("收费站") ? "收费站模型已预览 · 正在后台校验地形，可继续调整" : "正在生成道路与路口完整预览 · 可继续调整";
                           this.init();
                           return;
                        }

                        if (this.queuedDraft != null && this.mode.equals("路内收费站")) {
                           this.readLanePreview(t);
                           this.removalPreview.clear();

                           for (Tag item : t.getList("Removal", 10)) {
                              this.removalPreview.add(((CompoundTag)item).getUUID("Id"));
                           }

                           this.awaitingDraftReview = true;
                           this.status = "收费站模型已预览 · 正在后台校验地形";
                           this.init();
                           return;
                        }

                        String why = t.getString("QueueReason");
                        this.status = (why.isBlank() ? "后台规划" : why) + " · 可提交施工或在施工任务中确认";
                     }

                     if (!this.precise) {
                        this.init();
                     }
                  }
               } else if (t.getBoolean("DraftJobReply")) {
                  if (t.getLong("Request") == this.request && this.queuedDraft != null && (!t.hasUUID("JobId") || this.queuedDraft.equals(t.getUUID("JobId")))) {
                     this.receiveDraftJob(t);
                  }
               } else if (t.getBoolean("JobReply")) {
                  if (this.mode.equals("施工任务")) {
                     this.jobPanel.receive(t);
                  }
               } else if (t.getLong("Request") == this.request) {
                  if (!t.getBoolean("ParkingProgress") && !t.getBoolean("ZoneProgress") && !t.getBoolean("MetroProgress") && !t.getBoolean("VegetationProgress")) {
                     this.selectedDecor.reply(t);
                     this.waiting = false;
                     if (t.getBoolean("Error")) {
                        this.nodeReview.failed(t.getLong("Request"));
                        this.inspectionRequested = false;
                        this.slipError = this.mode.equals("独立转弯车道");
                     }

                     if (t.getBoolean("BatchDone")) {
                        this.nodeReview.complete(t.getLong("Request"));
                     }

                     if (t.hasUUID("Inspection")) {
                        this.inspection = t.getUUID("Inspection");
                     }

                     if (t.getBoolean("InspectionUpdate")) {
                        if (t.getBoolean("InspectionInvalid")) {
                           this.cancelTemplatePreview();
                           this.inspection = null;
                           this.inspectionRequested = false;
                        }

                        if (t.getBoolean("InspectionComplete")) {
                           this.inspectionRequested = false;
                        }

                        for (Tag value : t.getList("Issues", 10)) {
                           CompoundTag issue = (CompoundTag)value;
                           Point3 at = GraphStorage.point(issue);
                           this.issues.add(at);
                           this.reasons.add(issue.getString("Reason"));
                           if (this.conflictAt == null) {
                              this.conflictAt = at;
                           }
                        }

                        if (!t.contains("Issues") || t.contains("Text")) {
                           if (t.contains("IssueAt")) {
                              this.conflictAt = GraphStorage.point(t.getCompound("IssueAt"));
                              this.issues.add(this.conflictAt);
                              this.reasons.add(t.getString("Reason"));
                           }

                           this.inspectionClear = t.getBoolean("Clear");
                           this.status = t.getString("Text");
                           this.init();
                        }
                     } else {
                        if (t.contains("RingImpact")) {
                           this.ringImpact.read(t);
                        }

                        if (t.contains("FittedRoad")) {
                           RoadGraph.Segment road = GraphStorage.readSegment(t.getCompound("FittedRoad"));
                           this.interchangePreview.add(new CityEditor.Surface(road, road.ribbon(), 0L));
                        } else if (t.contains("DesignCenter")) {
                           this.cacheInterchangePreview(t);
                        } else {
                           if (t.contains("Deltas")) {
                              this.terrainPreview = t;
                           }

                           if (t.contains("Crossings")) {
                              this.crossingPreview = t.getList("Crossings", 10);
                           }

                           if (t.contains("LaneSockets")) {
                              this.socketPreview = t.getList("LaneSockets", 10);
                           }

                           if (t.contains("Removal")) {
                              for (Tag item : t.getList("Removal", 10)) {
                                 this.removalPreview.add(((CompoundTag)item).getUUID("Id"));
                              }
                           }

                           this.readLanePreview(t);
                           if (this.accessPreview && !this.lanePreviewRoads.isEmpty()) {
                              this.draft = null;
                           }

                           if (this.rampTool && !this.lanePreviewRoads.isEmpty()) {
                              this.draft = null;
                           }

                           if (t.getBoolean("PageOnly")) {
                              if (this.terrainDialog) {
                                 this.init();
                              }
                           } else {
                              this.status = t.getString("Text");
                              if (this.metro()) {
                                 this.metroPanel.receive(t);
                                 this.metroScene.receive(t);
                              }

                              if (this.zoning()) {
                                 this.zonePanel.receive(t);
                              }

                              if (t.getBoolean("ParkingBuilt")) {
                                 this.parkingPanel.built();
                                 this.status = t.getString("Text");
                              }

                              if (t.getBoolean("Planted")) {
                                 this.plantingPanel.clear();
                              }

                              if (t.contains("TaperLength") && t.getDouble("TaperLength") > 0.0) {
                                 this.status = String.format(Locale.ROOT, "合流 %.2f m · 接入点已固定", t.getDouble("TaperLength"));
                              }

                              this.readStagedPreview(t);
                              if (this.mode.equals("节点") && t.contains("PreviewSegments") && !t.contains("LanePreviewRoads")) {
                                 this.updateNodePreview();
                              }

                              if (this.previewingMarkings() && t.contains("PreviewSegments") && this.lanePreviewIndex == null) {
                                 this.markingPanel.previewHubs();
                              }

                              if (this.lanePreviewIndex == null && t.contains("BridgePiers")) {
                                 this.railPreviewParts = GraphStorage.readPiers(t).piers().stream().flatMap(p -> p.parts().stream()).toList();
                              }

                              if (this.lanePreviewIndex == null && t.contains("CutPreviews")) {
                                 ArrayList<RoadFixtures.Part> parts = new ArrayList<>(this.railPreviewParts);

                                 for (Tag entry : t.getList("CutPreviews", 10)) {
                                    RoadGraph.Segment road = GraphStorage.readSegment((CompoundTag)entry);
                                    RoadCut.fittings(parts, road.ribbon(), road.edge());
                                 }

                                 this.railPreviewParts = List.copyOf(parts);
                              }

                              if (t.contains("RailPreviews")) {
                                 this.extraRailPreviews.clear();
                                 ArrayList<RoadFixtures.Part> parts = new ArrayList<>();
                                 boolean first = true;

                                 for (Tag item : t.getList("RailPreviews", 10)) {
                                    RoadGraph.Segment rail = GraphStorage.readSegment((CompoundTag)item);
                                    RoadRibbon ribbon = rail.ribbon();
                                    parts.addAll(RoadFixtures.generate(rail, ribbon));
                                    if (first) {
                                       this.draft = ribbon;
                                       this.drawingProfile = rail.edge().profile();
                                       first = false;
                                    } else {
                                       this.extraRailPreviews.add(new CityEditor.Surface(rail, ribbon, 0L));
                                    }
                                 }

                                 this.railPreviewParts = List.copyOf(parts);
                              }

                              if (t.hasUUID("Token")) {
                                 this.token = t.getUUID("Token");
                                 this.status = this.status + " · Enter 建造";
                              } else if (t.hasUUID("BatchToken")) {
                                 this.batchToken = t.getUUID("BatchToken");
                                 this.nodeReview.ready(t.getLong("Request"));
                                 if (!t.contains("TaperLength")) {
                                    this.status = this.status + (this.mode.equals("节点") ? " · Enter 确认整批，Esc 取消整批" : " · Enter 确认");
                                 }
                              } else if (t.getBoolean("BatchDone") && this.editingFixture()) {
                                 this.leaveFixture();
                                 this.status = "设施变更已保存";
                              } else if (t.getBoolean("BatchDone") && this.mode.equals("龙门架") && this.gantryPanel.adding() && this.singleRoad()) {
                                 this.reset();
                                 this.gantryPanel.select(-1);
                                 this.status = "已安装，点选另一位置继续新建，或从左侧编辑已有标牌";
                              } else if (t.getBoolean("BatchDone") && this.mode.equals("标线")) {
                                 this.markingPanel.clear();
                                 this.invalidate();
                                 this.status = "局部标线已保存，可继续框选";
                              } else if (t.getBoolean("BatchDone") && this.junctionChild) {
                                 this.backToJunction();
                                 this.status = "变更已保存";
                              } else if (t.getBoolean("BatchDone")) {
                                 if (this.speedPanel && this.containsRail()) {
                                    this.speedPanel = false;
                                 }

                                 if (this.mode.equals("路内收费站") || this.mode.equals("龙门架")) {
                                    this.mode = "设施";
                                 } else if (this.mode.equals("环岛") || this.mode.equals("独立转弯车道")) {
                                    this.mode = "绘制";
                                 }

                                 this.selection.clear();
                                 this.dragNode = null;
                                 this.taperPanel.open = false;
                                 this.movingObjects = false;
                                 this.reset();
                                 this.status = "变更已保存";
                              } else if (t.hasUUID("EndId")) {
                                 this.reset();
                                 if (this.mode.equals("收费站")) {
                                    this.status = "收费站已建成，A、B 端可接道路";
                                 } else if (this.rampTool) {
                                    this.status = "匝道已建成 · 可选择下一对车道";
                                 } else if (this.railMode) {
                                    this.status = "路基已建成 · 可继续选轨";
                                 } else {
                                    this.start = GraphStorage.point(t.getCompound("End"));
                                    this.startId = t.getUUID("EndId");
                                    this.freeDrawing = this.curved && !this.circular;
                                    this.drawingProfile = this.profile;
                                    if (this.autoParallel()) {
                                       this.configureParallelRange();
                                    }

                                    this.suppressHover = true;
                                    this.status = "已建成 · 点击继续绘制，Esc 结束";
                                 }
                              } else if (t.getBoolean("Error")) {
                                 this.token = null;
                                 this.batchToken = null;
                              }

                              if (this.freeRamp.active()) {
                                 this.freeRamp.receive(t);
                                 if (t.getBoolean("BatchDone")) {
                                    this.status = "匝道已建成 · 继续点选下一条匝道起点";
                                 }
                              }

                              if (this.mode.equals("龙门架")) {
                                 this.gantryPanel.received(t);
                              }

                              if (!this.precise) {
                                 this.init();
                              }
                           }
                        }
                     }
                  } else {
                     this.status = t.getString("Text");
                     this.waiting = true;
                  }
               }
            }
         }
      }
   }

   public boolean mouseClicked(double x, double y, int button) {
      if (this.waiting && this.mode.equals("自动立交") && button != 2) {
         return true;
      } else if (!this.terrainDialog && !this.bridgePanel) {
         if (this.mode.equals("横截面") && this.roadPresets == null && !this.naming && button == 0) {
            double lx = x / this.scale();
            double ly = y / this.scale();
            this.pressX = x;
            this.pressY = y;
            this.dragBand = this.paletteDrag = -1;
            this.bandDragging = false;
            this.dropMarker = Double.NaN;
            if (lx >= 20.0 && lx < 175.0 && ly >= 100.0) {
               int index = (int)((ly - 100.0) / 28.0);
               if (index < components.length && ly < 124 + index * 28) {
                  this.paletteDrag = index;
                  this.addComponent = index;
                  this.init();
                  return true;
               }
            }
         }

         if (super.mouseClicked(x / this.scale(), y / this.scale(), button)) {
            return true;
         } else if (this.mode.equals("逐车道连接图")) {
            if (button == 0 && !this.waiting) {
               this.laneConnections.click(x / this.scale(), y / this.scale());
            }

            return true;
         } else if (button == 2 && this.cameraInView(x, y)) {
            this.setFocused(null);
            this.viewportMiddleHeld = true;
            this.startOrbit();
            return true;
         } else if (this.zoning() && this.zonePanel.presets.active()) {
            if (button == 0 && this.inView(x, y)) {
               this.setFocused(null);
               this.zonePanel.presets.pick(x, y);
            }

            return true;
         } else if (!this.inView(x, y)) {
            return true;
         } else {
            this.setFocused(null);
            if (button == 1) {
               this.viewportRightHeld = true;
               this.viewportRightDragged = false;
               this.viewportPressX = x;
               this.viewportPressY = y;
               return true;
            } else if (this.freeRamp.active()) {
               return this.freeRamp.click(x, y, button);
            } else if (this.blockMode()) {
               if (button == 0) {
                  this.blockTool.hover(x, y, this.width, this.height);
                  this.blockTool.click(hasControlDown());
               }

               return true;
            } else if (this.modelMenu()) {
               return true;
            } else if (this.metro()) {
               if (button == 0 && !this.waiting) {
                  if (this.metroPanel.picking()) {
                     this.metroPanel.pickSiding(x, y, this.pickRail(x, y, false));
                  } else if (!this.metroPanel.selectAt(x, y)) {
                     this.metroPanel.place(this.pointing(x, y));
                  }
               }

               return true;
            } else if (button == 0 && this.pickDrawingReference(x, y)) {
               return true;
            } else if (button == 0 && this.lockedParallel()) {
               this.parallelDragging = true;
               if (this.parallelPlacement || this.start == null) {
                  this.parallelPlacement = false;
                  this.updateParallel(this.onPlane(x, y, this.parallelY));
                  this.prepare();
               }

               return true;
            } else if (this.zoning()) {
               if (button == 0 && !this.waiting && !hasShiftDown() && this.zonePanel.toggle(x, y)) {
                  return true;
               } else {
                  if (button == 0 && !this.waiting && this.selectAt(x, y, false)) {
                     CityEditor.Surface road = this.inspected();
                     this.selection.clear();
                     this.zonePanel.begin(road, road == null ? null : this.zonePoint(x, y, road.segment().edge().id()));
                  } else if (button == 0 && !this.waiting && this.zonePanel.detached()) {
                     this.zonePanel.site(this.pointing(x, y));
                  }

                  return true;
               }
            } else if (this.parking()) {
               if (button == 0 && !this.waiting) {
                  this.parkingPanel.begin(this.pointing(x, y));
               }

               return true;
            } else if (this.mode.equals("植树")) {
               this.plantingPanel.click(button == 0 ? this.pointing(x, y) : null, button);
               return true;
            } else if (this.mode.equals("标线")) {
               if (button == 0 && !this.waiting) {
                  this.markingPanel.begin(x, y);
               }

               return true;
            } else if (button == 1 && !this.waiting && this.mode.equals("自动立交") && this.placeTemplate) {
               this.clearDesignPlacement();
               return true;
            } else if (this.decorMode()) {
               if (button == 0 && !this.waiting) {
                  if (hasControlDown() && !this.facilitySnap && !this.removingDecor && this.decorPreview != null) {
                     this.decorLifting = true;
                     this.decorHeight = this.decorPreview.foot.y();
                  } else {
                     this.streetDecorClick(x, y);
                  }
               }

               return true;
            } else if (this.designScreen() && button == 0 && !this.waiting) {
               if (this.mode.equals("自动立交")) {
                  if (this.placeTemplate) {
                     if (this.templateCenter == null) {
                        this.templateCenter = this.pick(x, y);
                        if (this.templateCenter != null) {
                           this.designPreview();
                        }
                     } else if (!this.inspectionRequested && this.interchangePreview.isEmpty()) {
                        this.designPreview();
                     }

                     this.templateDragAnchor = this.templateCenter == null ? null : this.onPlane(x, y, this.templateCenter.y());
                  } else {
                     this.invalidate();
                     if (this.selectAt(x, y, true) && this.selection.size() >= 2) {
                        this.designPreview();
                     } else {
                        this.init();
                     }
                  }
               } else {
                  RoadJunctions.Hub hub = this.mode.equals("路口") ? this.junctionAt(x, y) : null;
                  if (hub != null) {
                     this.focusedJunction = hub.node().id();
                     this.selection.clear();

                     for (UUID id : hub.cuts().keySet()) {
                        CityEditor.Surface road = CityEditor.surface(id);
                        if (road != null) {
                           this.selection.put(id, road.version());
                        }
                     }
                  } else {
                     this.selectAt(x, y, false);
                  }

                  this.init();
               }

               return true;
            } else if (this.designScreen()) {
               return true;
            } else if (this.mode.equals("环岛") && button == 0 && !this.waiting && this.editRing == null) {
               Point3 center = this.pick(x, y);
               if (center != null) {
                  this.ringCenter = center;
                  this.previewRoundabout();
                  this.init();
               }

               return true;
            } else if (this.mode.equals("路内收费站")) {
               if (button == 0 && !this.waiting && !this.inlinePanel.editing()) {
                  this.inlinePanel.pick(this.gantryStation(x, y));
               }

               return true;
            } else if (this.mode.equals("路口信号") || this.mode.equals("独立转弯车道")) {
               return true;
            } else if (this.waiting) {
               return true;
            } else if (this.mode.equals("龙门架")) {
               if (button == 0) {
                  if (hasControlDown() && !this.facilitySnap) {
                     this.gantryPanel.beginHeight();
                  } else {
                     this.gantryPanel.click(this.gantryStation(x, y));
                  }
               }

               return true;
            } else if (this.taperPanel.open && button == 0) {
               if (this.taperPanel.picking) {
                  this.taperPanel.pick(this.pick(x, y));
               }

               return true;
            } else if (this.editingFixture()) {
               if (button == 0 && !this.waiting) {
                  this.grabFixture(x, y);
               }

               return true;
            } else if (this.mode.equals("框选") && button == 0) {
               if (hasShiftDown() || !this.grabToll(x, y) && !this.grabFixture(x, y)) {
                  if (this.selectedDecor.active()) {
                     this.selectedDecor.clear();
                     this.init();
                  }

                  if (!hasShiftDown()) {
                     this.selection.clear();
                  }

                  this.boxX = this.boxEndX = x;
                  this.boxY = this.boxEndY = y;
                  this.boxing = true;
                  this.invalidate();
                  return true;
               } else {
                  return true;
               }
            } else {
               if (this.mode.equals("绘制") && button == 0 && this.end != null) {
                  this.handle = this.nearestHandle(x, y);
                  this.draftHandleMoved = false;
                  if (this.handle >= 0) {
                     return true;
                  }
               }

               if (button == 0 && this.autoParallel()) {
                  Point3 pointer = this.onPlane(x, y, this.parallelY);
                  if (pointer == null) {
                     return true;
                  } else {
                     try {
                        this.activeParallelRange();
                        ParallelRoadGeometry.Projection at = ParallelRoadGeometry.project(this.parallelSources, pointer);
                        if (this.start == null) {
                           this.parallelRange = new ParallelRoadGeometry.Range(at.position(), at.position(), at.lateral(), this.parallelY);
                           this.invalidate();
                           this.showParallelRange(false);
                           this.drawingProfile = this.profile;
                           this.status = "点击平行道路终点 · 两端保持同一横向距离";
                        } else {
                           this.parallelRange = new ParallelRoadGeometry.Range(
                              this.parallelRange.from(), at.position(), this.parallelRange.lateral(), this.parallelRange.y()
                           );
                           this.invalidate();
                           this.showParallelRange(true);
                           this.prepare();
                        }
                     } catch (IllegalArgumentException var17) {
                        this.status = var17.getMessage();
                     }

                     return true;
                  }
               } else if (this.mode.equals("节点") && button == 0) {
                  this.handle = this.nearestHandle(x, y);
                  this.draftHandleMoved = false;
                  if (this.handle < 0 && this.pickStoredHandle(x, y)) {
                     return true;
                  } else {
                     if (this.handle < 0) {
                        double best = 10.0F * this.scale();
                        RoadGraph.Node node = null;

                        for (CityEditor.Surface surface : CityEditor.surfaces()) {
                           if (this.eligible(surface.segment().edge().id())) {
                              RoadGraph.Segment shown = this.nodeEdits.shown(surface.segment());

                              for (RoadGraph.Node n : List.of(shown.start(), shown.end())) {
                                 double[] xy = this.project(n.position());
                                 if (xy != null) {
                                    double dist = Math.hypot(xy[0] - x, xy[1] - y);
                                    if (dist < best) {
                                       best = dist;
                                       node = n;
                                    }
                                 }
                              }
                           }
                        }

                        if (node != null) {
                           for (UUID idx : ContinuousCollision.incidentRoads(this.mc.level, node.id())) {
                              CityEditor.Surface surfacex = CityEditor.surface(idx);
                              if (surfacex != null && surfacex.segment().edge().freeRamp() != null) {
                                 this.freeRamp.open(surfacex.segment().edge().freeRamp());
                                 this.freeRamp.click(x, y, 0);
                                 return true;
                              }
                           }

                           this.invalidate(true);
                           this.dragNode = node.id();
                           this.dragOrigin = this.dragPosition = node.position();
                           this.selection.clear();
                           ArrayList<NodeEditDraft.Source> incident = new ArrayList<>();

                           for (UUID idxx : ContinuousCollision.incidentRoads(this.mc.level, this.dragNode)) {
                              CityEditor.Surface surfacex = CityEditor.surface(idxx);
                              if (surfacex != null) {
                                 this.selection.put(idxx, surfacex.version());
                                 incident.add(new NodeEditDraft.Source(surfacex.segment(), surfacex.version()));
                              }
                           }

                           try {
                              this.nodeEdits.beginNode(this.dragNode, incident);
                              this.refreshNodeDraft();
                           } catch (IllegalArgumentException var18) {
                              this.dragNode = null;
                              this.status = var18.getMessage();
                              return true;
                           }

                           this.status = "拖动节点 · Ctrl 加拖动调高 · Enter 确认整批，Esc 取消整批";
                           return true;
                        }
                     }

                     this.status = this.handle < 0 ? "选择道路端点或草稿控制柄" : "拖动平移 · Ctrl 加拖动调高";
                     return true;
                  }
               } else if (button == 1) {
                  if (this.end != null) {
                     this.end = null;
                     this.snapEnd = null;
                     this.invalidate();
                  } else if (this.freeDrawing && !this.throughPoints.isEmpty()) {
                     this.throughPoints.remove(this.throughPoints.size() - 1);
                     this.throughClick = 0L;
                     this.lastThroughSnap = null;
                  } else if (this.bend != null) {
                     this.bend = null;
                  } else {
                     this.reset();
                  }

                  this.rebuild(this.hover);
                  if (this.rampTool) {
                     this.init();
                  }

                  return true;
               } else if (button != 0) {
                  return false;
               } else if (this.railMode) {
                  Camera cam = this.mc.gameRenderer.getMainCamera();
                  Vec3 ray = cam.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
                  RailSelection.Hit hit = RailSelection.mtrAvailable() ? MtrRailPick.track(cam.getPosition(), ray) : null;
                  if (!hasShiftDown() && (this.railStart == null || this.railEnd != null) && RailSelection.createAvailable()) {
                     try {
                        RailSelection.Hit create = CreateRailPick.track(this.mc.level, cam.getPosition(), ray, hit == null ? 510.0 : hit.depth());
                        if (create != null) {
                           hit = create;
                        }
                     } catch (IllegalArgumentException var19) {
                        this.status = var19.getMessage();
                        return true;
                     }
                  }

                  RailSelection.Pair pair = hit == null ? null : hit.pair();
                  if (pair == null || this.railStart != null && this.railEnd == null) {
                     BlockPos pos = this.pickRail(x, y, hasShiftDown() || this.railStart != null && this.railEnd == null);
                     if (pos == null) {
                        this.status = "请点选已加载的 MTR 4.1.x 或机械动力轨道";
                        return true;
                     } else {
                        Point3 point = new Point3(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                        if (this.railStart == null) {
                           this.railStart = pos;
                           this.start = point;
                           this.status = "选择轨道终点";
                        } else {
                           if (this.railEnd != null && !this.railPairs.isEmpty()) {
                              this.railPairs.remove(this.railPairs.size() - 1);
                           }

                           this.railEnd = pos;
                           this.end = point;
                           this.railPairs.add(new RailSelection.Pair(this.railStart, this.railEnd));
                           this.prepare();
                        }

                        return true;
                     }
                  } else {
                     if (this.railEnd != null && !this.railPairs.isEmpty()) {
                        this.railPairs.remove(this.railPairs.size() - 1);
                     }

                     this.railStart = pair.from();
                     this.railEnd = pair.to();
                     this.start = trackPoint(this.railStart);
                     this.end = trackPoint(this.railEnd);
                     this.railPairs.add(pair);
                     this.status = "已选整段铁轨 · 两端节点已定位";
                     this.prepare();
                     return true;
                  }
               } else {
                  Point3 p = this.pick(x, y);
                  if (p == null) {
                     this.status = this.rampTool ? "请点选已有道路的机动车道" : "请选择已加载的地表";
                     return true;
                  } else {
                     if (this.start == null) {
                        this.start = p;
                        this.snapStart = this.snapHover;
                        this.startId = this.snapStart == null ? null : this.snapStart.node();
                        this.drawingProfile = this.profile;
                        if (this.levelFromFirst && !this.rampTool && !this.railMode && this.mode.equals("绘制")) {
                           this.levelFromFirst = false;
                           this.fixedY = p.y();
                           this.heightInput = Double.toString(p.y());
                        }

                        this.freeDrawing = this.curved && !this.circular;
                        this.status = this.rampTool
                           ? "请选择汇入车道上的接点 · 两点确定后自动生成匝道"
                           : (this.circular ? "点击圆弧经过点" : (this.freeDrawing ? "左键添加经过点，双击最后一点或按 Enter 预览" : "点击终点"));
                        if (this.rampTool) {
                           this.init();
                        }
                     } else if (this.freeDrawing && this.end == null) {
                        long now = Util.getMillis();
                        if (!this.throughPoints.isEmpty()
                           && now - this.throughClick <= 300L
                           && Math.hypot(x - this.throughX, y - this.throughY) <= 4.0F * this.scale()) {
                           this.finishThrough();
                           return true;
                        }

                        Point3 previous = this.throughPoints.isEmpty() ? this.start : this.throughPoints.get(this.throughPoints.size() - 1);
                        if (previous.distance(p) < 0.001) {
                           return true;
                        }

                        if (this.throughPoints.size() >= 255) {
                           this.status = "已达 256 个点，按 Enter 预览";
                           return true;
                        }

                        this.throughPoints.add(p);
                        this.lastThroughSnap = this.snapHover;
                        this.throughClick = now;
                        this.throughX = x;
                        this.throughY = y;
                        this.rebuild(p);
                        this.status = "已放置 " + (this.throughPoints.size() + 1) + " 个点 · 双击最后一点或按 Enter 预览";
                     } else if (this.circular && this.bend == null) {
                        this.bend = p;
                        this.status = "点击终点";
                     } else {
                        if (this.rampTool && this.snapHover == null) {
                           this.status = "请点选汇入车道";
                           return true;
                        }

                        this.end = p;
                        this.snapEnd = this.snapHover;
                        this.rebuild(this.end);
                        this.prepare();
                        if (this.rampTool || this.accessDraft != null) {
                           this.init();
                        }
                     }

                     return true;
                  }
               }
            }
         }
      } else {
         return super.mouseClicked(x / this.scale(), y / this.scale(), button);
      }
   }

   private void viewportRightClick() {
      if (!this.waiting) {
         if (this.pickingParallel || this.pickingHeight) {
            this.pickingParallel = this.pickingHeight = false;
            this.status = "已取消选择参考";
         } else if (this.freeRamp.active()) {
            this.freeRamp.back();
         } else if (this.metro()) {
            this.metroPanel.back();
         } else if (this.zoning()) {
            if (this.zonePanel.moving()) {
               this.zonePanel.cancelMove();
            } else {
               this.zonePanel.clear();
               this.init();
            }
         } else if (this.parking()) {
            this.parkingPanel.clear();
         } else if (this.mode.equals("植树")) {
            this.plantingPanel.click(null, 1);
         } else if (this.mode.equals("自动立交") && this.placeTemplate) {
            this.clearDesignPlacement();
         } else if (this.mode.equals("绘制") || this.mode.equals("收费站")) {
            if (this.lockedParallel()) {
               this.parallelPlacement = false;
               this.parallelReference = List.of();
               this.parallelRoad = null;
               this.reset();
               this.pickingParallel = true;
               this.status = "已撤回平行草稿 · 点击新的参考道路";
               this.init();
            } else {
               if (this.end != null) {
                  this.end = null;
                  this.snapEnd = null;
                  this.invalidate();
               } else if (this.freeDrawing && !this.throughPoints.isEmpty()) {
                  this.throughPoints.remove(this.throughPoints.size() - 1);
                  this.throughClick = 0L;
                  this.lastThroughSnap = null;
               } else if (this.bend != null) {
                  this.bend = null;
               } else {
                  this.reset();
               }

               this.rebuild(this.hover);
               this.init();
            }
         }
      }
   }

   public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
      if (button == 0 && this.blockMode() && this.blockTool.lifting) {
         this.blockTool.lift(-dy * this.zoom / this.height);
         return true;
      } else if (button == 1 && this.viewportRightHeld) {
         if (Math.hypot(x - this.viewportPressX, y - this.viewportPressY) > 3.0F * this.scale()) {
            this.viewportRightDragged = true;
         }

         return true;
      } else if (button == 2 && this.viewportMiddleHeld) {
         this.orbit(dx, dy);
         return true;
      } else if (this.freeRamp.active() && this.freeRamp.drag(x, y, button, dx, dy)) {
         return true;
      } else if (button == 0 && this.parallelDragging && this.lockedParallel()) {
         if (hasControlDown()) {
            this.parallelY = Mth.clamp(
               this.parallelY - dy * this.zoom / this.height, this.mc.level.getMinBuildHeight(), this.mc.level.getMaxBuildHeight() - 0.01
            );
            this.fixedY = this.parallelY;
            this.heightInput = Double.toString(this.parallelY);
            if (this.heightSnap) {
               this.snapHeightInput = this.heightInput;
            }

            this.updateParallel(null);
         } else {
            this.updateParallel(this.onPlane(x, y, this.parallelY));
         }

         return true;
      } else if (this.decorLifting && button == 0 && this.decorPreview != null) {
         this.decorHeight = this.decorPreview.foot.y() - dy * this.zoom / this.height;
         this.decorPreview = this.placementPreview(new Point3(this.decorPreview.foot.x(), this.decorHeight, this.decorPreview.foot.z()));
         return true;
      } else if (this.mode.equals("龙门架") && button == 0 && this.gantryPanel.dragging()) {
         this.gantryPanel.dragHeight(-dy * this.zoom / this.height);
         return true;
      } else if (this.editingDecor() && button == 0 && this.selectedDecor.dragging()) {
         this.selectedDecor.drag(x, y, -dy * this.zoom / this.height, hasControlDown());
         return true;
      } else if (this.editingFixture() && button == 0 && this.fixturePanel.dragging()) {
         this.fixturePanel.drag(x, y, -dy * this.zoom / this.height, hasControlDown());
         return true;
      } else if (this.zoning() && button == 0 && this.zonePanel.moving()) {
         this.zonePanel.move(x, y, this.inView(x, y), false);
         return true;
      } else if (this.zoning() && button == 0 && this.zonePanel.dragging()) {
         this.zonePanel.drag(this.inView(x, y) ? this.zonePoint(x, y, this.zonePanel.roadId()) : null, false);
         return true;
      } else if (this.parking() && button == 0 && this.parkingPanel.dragging()) {
         this.parkingPanel.drag(this.inView(x, y) ? this.pointing(x, y) : null, false);
         return true;
      } else if (this.metro() && button == 0 && this.metroPanel.dragging()) {
         this.metroPanel.drag(x, y, this.inView(x, y) ? this.pointing(x, y) : null, false);
         return true;
      } else if (this.mode.equals("标线") && button == 0 && this.markingPanel.dragging()) {
         this.markingPanel.drag(x, y);
         return true;
      } else if (this.bridgePanel) {
         return super.mouseDragged(x / this.scale(), y / this.scale(), button, dx / this.scale(), dy / this.scale());
      } else if (button != 0 || !this.mode.equals("横截面") || this.paletteDrag < 0 && this.dragBand < 0) {
         if (button == 0 && this.templateDragAnchor != null) {
            boolean vertical = hasControlDown();
            double plane = this.templateCenter.y() + this.templateShift.y;
            Point3 previous = vertical ? null : this.onPlane(x - dx, y - dy, plane);
            Point3 current = vertical ? null : this.onPlane(x, y, plane);
            Point3 shift = TemplateDrag.move(
               new Point3(this.templateShift.x, this.templateShift.y, this.templateShift.z), previous, current, vertical, -dy * this.zoom / this.height
            );
            this.templateShift = new Vec3(shift.x(), shift.y(), shift.z());
            return true;
         } else if (button == 2 && this.rotating) {
            this.orbit(dx, dy);
            return true;
         } else if (this.boxing && button == 0) {
            this.boxEndX = x;
            this.boxEndY = y;
            return true;
         } else if ((this.dragNode != null || this.handleRoad != null) && button == 0) {
            Point3 next = hasControlDown()
               ? new Point3(this.dragPosition.x(), this.dragPosition.y() - dy * this.zoom / this.height, this.dragPosition.z())
               : this.onPlane(x, y, this.dragPosition.y());
            if (next != null) {
               this.dragPosition = next;
               this.previewHandleDrag();
            }

            return true;
         } else if (button == 0 && this.handle >= 0 && !this.waiting) {
            Point3 p = this.draftHandles().get(this.handle);
            if (p == null) {
               return true;
            } else {
               Point3 q = hasControlDown() ? new Point3(p.x(), p.y() - dy * this.zoom / this.height, p.z()) : this.onPlane(x, y, p.y());
               if (q == null) {
                  return true;
               } else if (!this.autoParallel() || this.parallelRange == null || this.handle != 0 && this.handle != 2) {
                  if (this.rampTool) {
                     q = atY(q, Mth.clamp(q.y(), this.mc.level.getMinBuildHeight(), this.mc.level.getMaxBuildHeight() - 0.001));
                  }

                  if (this.levelLocked) {
                     if (this.handle != 0 && this.start != null) {
                        q = atY(q, this.start.y());
                     }
                  } else if (this.heightSnap && this.fixedY != null) {
                     q = atY(q, this.fixedY);
                  }

                  if (this.cardinalDraft() && (this.handle == 0 || this.handle == 2)) {
                     q = RoadSnapping.cardinal(q, this.handle == 0 ? (this.end == null ? this.hover : this.end) : this.start);
                  }

                  if (q.equals(p)) {
                     return true;
                  } else {
                     this.draftHandleMoved = true;
                     if (this.handle == 0) {
                        this.start = q;
                        this.startId = null;
                        this.snapStart = null;
                     } else if (this.handle == 1) {
                        this.bend = q;
                     } else if (this.handle == 2) {
                        this.end = q;
                        this.snapEnd = null;
                     } else {
                        this.throughPoints.set(this.handle - 3, q);
                     }

                     this.invalidate();
                     this.rebuild(this.end == null ? this.hover : this.end);
                     return true;
                  }
               } else if (q.equals(p)) {
                  return true;
               } else {
                  try {
                     ParallelRoadGeometry.Range next = this.parallelRange.moveEndpoint(this.parallelSources, this.handle == 0, q, hasControlDown());
                     if (Math.abs(next.from() - next.to()) < 1.0E-9) {
                        return true;
                     }

                     if (hasControlDown()) {
                        this.fixedY = next.y();
                        this.heightInput = Double.toString(next.y());
                        if (this.heightSnap) {
                           this.snapHeightInput = this.heightInput;
                        }
                     }

                     this.parallelRange = next;
                     this.draftHandleMoved = true;
                     this.invalidate();
                     this.showParallelRange(true);
                  } catch (IllegalArgumentException var16) {
                     this.status = var16.getMessage();
                  }

                  return true;
               }
            }
         } else {
            return super.mouseDragged(x / this.scale(), y / this.scale(), button, dx / this.scale(), dy / this.scale());
         }
      } else {
         this.bandPointerX = x;
         this.bandPointerY = y;
         if (Math.hypot(x - this.pressX, y - this.pressY) > 3.0F * this.scale()) {
            this.bandDragging = true;
         }

         return true;
      }
   }

   public boolean mouseReleased(double x, double y, int button) {
      if (button == 0 && this.blockTool.lifting) {
         this.blockTool.lifting = false;
         return true;
      } else if (button == 1 && this.viewportRightHeld) {
         boolean click = !this.viewportRightDragged;
         this.viewportRightHeld = this.viewportRightDragged = this.rotating = false;
         if (click) {
            this.viewportRightClick();
         }

         return true;
      } else if (button == 2 && this.viewportMiddleHeld) {
         this.viewportMiddleHeld = this.rotating = false;
         this.init();
         return true;
      } else if (this.freeRamp.active() && this.freeRamp.release(x, y, button)) {
         return true;
      } else if (button == 0 && this.parallelDragging) {
         this.parallelDragging = false;
         if (this.lockedParallel()) {
            this.prepare();
         }

         return true;
      } else if (this.terrainDialog || this.bridgePanel) {
         return super.mouseReleased(x / this.scale(), y / this.scale(), button);
      } else if (button == 0 && this.decorLifting) {
         this.decorLifting = false;
         return true;
      } else if (this.mode.equals("龙门架") && button == 0 && this.gantryPanel.dragging()) {
         this.gantryPanel.release();
         return true;
      } else if (this.editingDecor() && button == 0 && this.selectedDecor.dragging()) {
         this.selectedDecor.release();
         return true;
      } else if (this.editingFixture() && button == 0 && this.fixturePanel.dragging()) {
         this.fixturePanel.release();
         return true;
      } else if (this.zoning() && button == 0 && this.zonePanel.moving()) {
         this.zonePanel.move(x, y, this.inView(x, y), true);
         return true;
      } else if (this.zoning() && button == 0 && this.zonePanel.dragging()) {
         this.zonePanel.drag(this.inView(x, y) ? this.zonePoint(x, y, this.zonePanel.roadId()) : null, true);
         return true;
      } else if (this.parking() && button == 0 && this.parkingPanel.dragging()) {
         this.parkingPanel.drag(this.inView(x, y) ? this.pointing(x, y) : null, true);
         return true;
      } else if (this.metro() && button == 0 && this.metroPanel.dragging()) {
         this.metroPanel.drag(x, y, this.inView(x, y) ? this.pointing(x, y) : null, true);
         return true;
      } else if (this.mode.equals("标线") && button == 0 && this.markingPanel.dragging()) {
         this.markingPanel.release(x, y);
         return true;
      } else if (button == 0 && this.templateDragAnchor != null) {
         this.templateDragAnchor = null;
         if (this.templateShift.lengthSqr() > 1.0E-10) {
            this.templateCenter = this.templateCenter.add(new Point3(this.templateShift.x, this.templateShift.y, this.templateShift.z));
            this.designPreview();
         }

         this.templateShift = Vec3.ZERO;
         return true;
      } else if (button == 0 && this.mode.equals("横截面") && this.paletteDrag >= 0) {
         int palette = this.paletteDrag;
         boolean dragged = this.bandDragging;
         this.paletteDrag = -1;
         this.bandDragging = false;
         double lx = x / this.scale();
         double ly = y / this.scale();
         long now = Util.getMillis();
         if (dragged && ly >= 153.0 && ly <= 296.0 && lx >= 217.0 && lx <= this.canvasWidth() - 222) {
            this.addBandAt(this.dropAt(lx));
         } else if (!dragged && lx >= 20.0 && lx < 175.0 && ly >= 100 + palette * 28 && ly < 124 + palette * 28) {
            if (palette == this.lastPalette && now - this.paletteClick <= 300L) {
               this.addBandAt(this.bandIndex + 1);
               this.lastPalette = -1;
            } else {
               this.lastPalette = palette;
               this.paletteClick = now;
            }
         }

         this.bandDragging = false;
         return true;
      } else if (button == 0 && this.dragBand >= 0 && this.mode.equals("横截面")) {
         int from = this.dragBand;
         boolean dragged = this.bandDragging;
         this.dragBand = -1;
         this.bandDragging = false;
         double lx = x / this.scale();
         double ly = y / this.scale();
         int mapLeft = 217;
         int mapRight = this.canvasWidth() - 222;
         if (dragged && from < this.profile.bands().size() && ly >= 153.0 && ly <= 296.0 && lx >= mapLeft && lx <= mapRight) {
            int to = this.dropAt(lx);
            if (to > from) {
               to--;
            }

            if (to != from) {
               ArrayList<CrossSection.Band> bands = new ArrayList<>(this.profile.bands());
               CrossSection.Band moved = bands.remove(from);
               bands.add(to, moved);
               this.bandIndex = to;
               this.changedBands(bands);
            }
         }

         return true;
      } else {
         this.bandDragging = false;
         if (button == 2) {
            this.rotating = false;
         }

         if (button == 2) {
            this.init();
         }

         if (button == 0 && this.boxing) {
            this.boxing = false;
            if (Math.hypot(x - this.boxX, y - this.boxY) <= 3.0F * this.scale()) {
               if (!hasShiftDown()) {
                  this.focusedJunction = null;
                  if (this.junctionClick(x, y)) {
                     return true;
                  }
               }

               this.selectAt(x, y, hasShiftDown());
               this.init();
               return true;
            } else {
               this.previousHits = List.of();
               this.lastJunctionClick = this.focusedJunction = null;
               double l = Math.min(this.boxX, x) - 2.0;
               double t = Math.min(this.boxY, y) - 2.0;
               double w = Math.abs(x - this.boxX) + 4.0;
               double h = Math.abs(y - this.boxY) + 4.0;
               java.awt.geom.Rectangle2D.Double rect = new java.awt.geom.Rectangle2D.Double(l, t, w, h);

               for (CityEditor.Surface s : CityEditor.surfaces()) {
                  if (this.eligible(s.segment().edge().id())) {
                     UUID id = s.segment().edge().id();
                     if (this.intersectsBox(s, rect) && !this.propertySelection(this.selection).containsKey(id)) {
                        this.selection.put(id, s.version());
                     }
                  }
               }

               if (this.containsRail()) {
                  this.speedPanel = true;
                  this.propertiesClosed = false;
               } else if (this.speedPanel) {
                  this.readRoadProperties();
               }

               this.status = "已选 " + this.selection.size() + " 条道路";
               this.init();
               return true;
            }
         } else if (button != 0 || this.handleRoad == null && this.dragNode == null) {
            if (button == 0 && this.handle >= 0) {
               this.handle = -1;
               boolean moved = this.draftHandleMoved;
               this.draftHandleMoved = false;
               if (moved && this.end != null) {
                  this.prepare();
               }

               if (this.rampTool) {
                  this.init();
               }

               return true;
            } else {
               return super.mouseReleased(x / this.scale(), y / this.scale(), button);
            }
         } else {
            this.nodeEdits.finish();
            this.handleRoad = null;
            this.dragNode = null;
            if (!this.nodeEdits.empty()) {
               this.prepareNodeDraft();
            } else {
               this.invalidate();
               this.init();
            }

            return true;
         }
      }
   }

   public boolean mouseScrolled(double x, double y, double horizontal, double amount) {
      if (this.blockMode() && hasControlDown()) {
         this.blockTool.rotate(amount > 0.0 ? 1 : -1);
         return true;
      } else if (!this.cameraInView(x, y)) {
         return super.mouseScrolled(x / this.scale(), y / this.scale(), horizontal, amount);
      } else if (hasControlDown() && amount != 0.0) {
         int steps = amount > 0.0 ? 1 : -1;
         if (this.decorMode() && !this.removingDecor) {
            this.decorRotation = Math.floorMod(this.decorRotation + steps, 24);
            if (this.decorPreview != null) {
               this.decorPreview = this.placementPreview(this.decorPreview.foot);
            }

            return true;
         } else if (this.editingDecor()) {
            this.selectedDecor.rotate(steps);
            return true;
         } else if (this.editingFixture()) {
            this.fixturePanel.rotate(steps);
            return true;
         } else if (this.mode.equals("龙门架")) {
            this.gantryPanel.rotate(steps);
            return true;
         } else {
            this.cameraSpeed(steps);
            return true;
         }
      } else {
         double previousZoom = this.zoom;
         Vec3 anchor = this.pointing(x, y);
         double limit = Math.min(220.0, this.mc.options.getEffectiveRenderDistance() * 16 * 0.6);
         this.zoom = Mth.clamp(this.zoom * Math.pow(0.86, amount), 3.0, limit);
         if (anchor != null) {
            this.pivot = anchor.add(this.pivot.subtract(anchor).scale(this.zoom / previousZoom));
         }

         this.updateCamera();
         return true;
      }
   }

   private boolean intersectsBox(CityEditor.Surface surface, Rectangle2D rect) {
      RoadGraph.Edge edge = surface.segment().edge();
      RoadRibbon path = ContinuousCollision.ribbon(this.mc.level, edge.id());
      List<RoadRibbon.Station> stations = (path == null ? surface.ribbon() : path).stations();
      double left = -edge.profile().width() / 2.0;
      java.awt.geom.Path2D.Double polygon = new java.awt.geom.Path2D.Double();

      for (CrossSection.Band band : edge.profile().bands()) {
         double right = left + band.width();
         double[] prevL = null;
         double[] prevR = null;

         for (RoadRibbon.Station station : stations) {
            double[] l = this.project(RoadFixtures.offset(station.at(left), 0.0, band.height(), 0.0));
            double[] r = this.project(RoadFixtures.offset(station.at(right), 0.0, band.height(), 0.0));
            if (l != null && r != null && prevL != null && prevR != null) {
               polygon.reset();
               polygon.moveTo(prevL[0], prevL[1]);
               polygon.lineTo(l[0], l[1]);
               polygon.lineTo(r[0], r[1]);
               polygon.lineTo(prevR[0], prevR[1]);
               polygon.closePath();
               if (polygon.intersects(rect)) {
                  return true;
               }
            }

            prevL = l;
            prevR = r;
         }

         left = right;
      }

      return false;
   }

   Point3 onPlane(double x, double y, double heightY) {
      Camera cam = this.mc.gameRenderer.getMainCamera();
      Vec3 origin = cam.getPosition();
      Vec3 dir = cam.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height));
      if (Math.abs(dir.y) < 1.0E-8) {
         return null;
      } else {
         double t = (heightY - origin.y) / dir.y;
         return t <= 0.0 ? null : new Point3(origin.x + dir.x * t, heightY, origin.z + dir.z * t);
      }
   }

   private BlockPos pickRail(double x, double y, boolean manualCreate) {
      Camera cam = this.mc.gameRenderer.getMainCamera();
      Vec3 origin = cam.getPosition();
      Vec3 dir = cam.getNearPlane().getPointOnPlane((float)(2.0 * x / this.width - 1.0), (float)(1.0 - 2.0 * y / this.height)).normalize();
      return (BlockPos)BlockGetter.traverseBlocks(origin, origin.add(dir.scale(510.0)), this.mc.level, (level, pos) -> {
         if (!level.hasChunkAt(pos)) {
            return null;
         } else {
            net.minecraft.world.level.block.Block block = level.getBlockState(pos).getBlock();
            return !RailSelection.node(block) || !manualCreate && RailSelection.createNode(block) ? null : pos.immutable();
         }
      }, level -> null);
   }

   double[] project(Point3 p) {
      if (p == null) {
         return null;
      } else {
         Camera cam = this.mc.gameRenderer.getMainCamera();
         NearPlane near = cam.getNearPlane();
         Vec3 front = near.getPointOnPlane(0.0F, 0.0F);
         Vec3 left = near.getPointOnPlane(1.0F, 0.0F).subtract(front);
         Vec3 up = near.getPointOnPlane(0.0F, 1.0F).subtract(front);
         Vec3 delta = new Vec3(p.x(), p.y(), p.z()).subtract(cam.getPosition());
         double d = delta.dot(front);
         if (d <= 0.0) {
            return null;
         } else {
            double ratio = front.lengthSqr() / d;
            return new double[]{
               this.width * 0.5 * (1.0 + ratio * delta.dot(left) / left.lengthSqr()), this.height * 0.5 * (1.0 - ratio * delta.dot(up) / up.lengthSqr()), d
            };
         }
      }
   }

   private boolean pickStoredHandle(double x, double y) {
      if (this.selection.size() != 1) {
         return false;
      } else {
         CityEditor.Surface surface = this.inspected();
         if (surface != null && surface.segment().edge().rail().sources().isEmpty()) {
            RoadGraph.Edge e = this.nodeEdits.shown(surface.segment()).edge();
            double best = 9.0F * this.scale();
            Point3 picked = null;

            for (boolean outgoing : new boolean[]{true, false}) {
               Point3 position = outgoing ? e.out() : e.in();
               double[] xy = this.project(position);
               if (xy != null) {
                  double d = Math.hypot(xy[0] - x, xy[1] - y);
                  if (d < best) {
                     best = d;
                     this.outgoingHandle = outgoing;
                     picked = position;
                  }
               }
            }

            if (picked == null) {
               return false;
            } else if (e.freeRamp() != null) {
               this.freeRamp.open(e.freeRamp());
               return true;
            } else {
               this.invalidate(true);
               this.handleRoad = e.id();
               this.dragPosition = this.dragOrigin = picked;

               try {
                  this.nodeEdits.beginHandle(new NodeEditDraft.Source(surface.segment(), surface.version()), this.outgoingHandle);
                  this.refreshNodeDraft();
               } catch (IllegalArgumentException var18) {
                  this.handleRoad = null;
                  this.status = var18.getMessage();
                  return false;
               }

               this.status = "拖动曲线柄 · Ctrl 加拖动调高 · Enter 确认整批，Esc 取消整批";
               return true;
            }
         } else {
            return false;
         }
      }
   }

   private void previewHandleDrag() {
      try {
         this.nodeEdits.drag(this.dragPosition);
         this.refreshNodeDraft();
      } catch (IllegalArgumentException var2) {
         this.status = var2.getMessage();
      }
   }

   private void refreshNodeDraft() {
      HashSet<UUID> retained = new HashSet<>();

      for (RoadGraph.Segment road : this.nodeEdits.roads()) {
         UUID id = road.edge().id();
         retained.add(id);
         CityEditor.Surface old = this.staged.get(id);
         if (old == null || old.segment() != road) {
            if (old != null) {
               CityEditor.release(old);
            }

            this.staged.put(id, new CityEditor.Surface(road, road.ribbon(), this.nodeEdits.version(id)));
            this.stagedFixtures.remove(id);
         }
      }

      this.staged.entrySet().removeIf(entry -> {
         if (retained.contains(entry.getKey())) {
            return false;
         } else {
            CityEditor.release(entry.getValue());
            CityEditor.Surface live = CityEditor.surface(entry.getKey());
            if (this.lanePreviewIndex != null && live != null) {
               this.lanePreviewIndex.install(live.segment());
               this.lanePreviewRoads.put(entry.getKey(), live);
            }

            this.stagedFixtures.remove(entry.getKey());
            return true;
         }
      });
      this.updateNodePreview();
   }

   private void prepareNodeDraft() {
      this.invalidate(true);
      this.refreshNodeDraft();
      CompoundTag msg = EditorNetwork.message("batchPrepare");
      msg.putLong("Request", this.request);
      msg.putString("Op", "nodeBatch");
      msg.putUUID("DraftId", this.nodeReview.begin(this.request));
      msg.put("NodeEdits", NodeEditDraft.write(this.nodeEdits.edits()));
      this.waiting = true;
      EditorNetwork.send(msg);
      this.status = "正在校验整批节点修改";
      this.init();
   }

   private void cancelNodeDraft() {
      if (this.nodeReview.committing()) {
         this.status = "整批节点正在提交，请等待服务端结果";
      } else {
         this.dragNode = this.handleRoad = null;
         this.invalidate();
         this.waiting = false;
         this.status = "已取消整批未确认的节点修改";
         this.init();
      }
   }

   private void updateNodePreview() {
      if (this.staged.isEmpty()) {
         this.clearLanePreview();
      } else {
         if (this.lanePreviewIndex == null) {
            this.lanePreviewIndex = new SpatialRoads();
            LinkedHashMap<UUID, CityEditor.Surface> touched = new LinkedHashMap<>(this.staged);

            for (CityEditor.Surface surface : this.staged.values()) {
               for (RoadGraph.Node node : List.of(surface.segment().start(), surface.segment().end())) {
                  for (UUID id : ContinuousCollision.incidentRoads(this.mc.level, node.id())) {
                     CityEditor.Surface nearby = CityEditor.surface(id);
                     if (nearby != null) {
                        touched.putIfAbsent(id, nearby);
                     }
                  }
               }
            }

            HashSet<UUID> context = new HashSet<>();

            for (CityEditor.Surface surface : touched.values()) {
               for (RoadGraph.Node node : List.of(surface.segment().start(), surface.segment().end())) {
                  context.addAll(ContinuousCollision.incidentRoads(this.mc.level, node.id()));
               }
            }

            context.removeAll(touched.keySet());

            for (UUID idx : context) {
               CityEditor.Surface surface = CityEditor.surface(idx);
               if (surface != null) {
                  this.lanePreviewIndex.install(surface.segment());
               }
            }

            for (Entry<UUID, CityEditor.Surface> entry : touched.entrySet()) {
               if (!this.staged.containsKey(entry.getKey())) {
                  this.lanePreviewIndex.install(entry.getValue().segment());
               }
            }

            for (Entry<UUID, CityEditor.Surface> entryx : touched.entrySet()) {
               if (!this.staged.containsKey(entryx.getKey())) {
                  this.lanePreviewRoads.put(entryx.getKey(), entryx.getValue());
               }
            }
         }

         for (Entry<UUID, CityEditor.Surface> entryxx : this.staged.entrySet()) {
            if (this.lanePreviewRoads.get(entryxx.getKey()) != entryxx.getValue()) {
               this.lanePreviewIndex.install(entryxx.getValue().segment());
               this.lanePreviewRoads.put(entryxx.getKey(), entryxx.getValue());
            }
         }
      }
   }

   private void drawStoredHandles(GuiGraphics g) {
      if (this.mode.equals("节点")) {
         for (UUID id : this.selection.keySet()) {
            CityEditor.Surface surface = this.staged.containsKey(id) ? this.staged.get(id) : CityEditor.surface(id);
            if (surface != null) {
               RoadGraph.Segment s = surface.segment();
               if (s.edge().rail().sources().isEmpty() && s.edge().freeRamp() == null) {
                  for (boolean outgoing : new boolean[]{true, false}) {
                     double[] n = this.project(outgoing ? s.start().position() : s.end().position());
                     double[] p = this.project(outgoing ? s.edge().out() : s.edge().in());
                     if (n != null && p != null) {
                        if (this.selection.size() == 1) {
                           PoseStack pose = g.pose();
                           pose.pushPose();
                           pose.translate(n[0] / this.scale(), n[1] / this.scale(), 0.0);
                           pose.mulPose(Axis.ZP.rotation((float)Math.atan2(p[1] - n[1], p[0] - n[0])));
                           g.fill(0, 0, Math.max(1, (int)(Math.hypot(p[1] - n[1], p[0] - n[0]) / this.scale())), 1, -10104595);
                           pose.popPose();
                           EditorStyle.box(g, (int)(p[0] / this.scale()) - 4, (int)(p[1] / this.scale()) - 4, 9, 9, -14074553, -10104595);
                        }

                        EditorStyle.box(g, (int)(n[0] / this.scale()) - 5, (int)(n[1] / this.scale()) - 5, 11, 11, -10104595, -1510925);
                     }
                  }
               }
            }
         }
      }
   }

   private int nearestHandle(double x, double y) {
      double best = 12.0F * this.scale();
      int index = -1;
      List<Point3> handles = this.draftHandles();

      for (int i = 0; i < handles.size(); i++) {
         double[] xy = this.project(handles.get(i));
         if (xy != null) {
            double dist = Math.hypot(xy[0] - x, xy[1] - y);
            if (dist < best) {
               best = dist;
               index = i;
            }
         }
      }

      return index;
   }

   public boolean keyReleased(int key, int scan, int mods) {
      if (key == 32) {
         this.rising = false;
      }

      if (key == 340) {
         this.leftShift = false;
      }

      if (key == 344) {
         this.rightShift = false;
      }

      return super.keyReleased(key, scan, mods);
   }

   public boolean keyPressed(int key, int scan, int mods) {
      if (this.helpPanel) {
         if (key == 256) {
            this.helpPanel = false;
            this.init();
         }

         return true;
      } else if (this.roadPresets != null) {
         if (key != 256) return super.keyPressed(key, scan, mods);
         this.roadPresets.cancel();
         return true;
      } else if (this.freeRamp.active() && !(this.getFocused() instanceof EditBox) && !this.waiting && this.freeRamp.key(key)) {
         return true;
      } else if (this.terrainDialog) {
         if (key == 256) {
            this.dismissTerrainConfirmation();
            return true;
         } else if (key != 257 && key != 335) {
            return super.keyPressed(key, scan, mods);
         } else {
            this.submit();
            return true;
         }
      } else if (key == 256 && this.layerPanel && !this.bridgePanel && !this.precise && !this.snapPanel) {
         this.closeLayerSettings();
         return true;
      } else if (key == 256 && this.showClearance && !this.bridgePanel && !this.precise && !this.snapPanel) {
         this.closeHeightSettings();
         return true;
      } else if (key == 256 && this.junctionChild && !this.bridgePanel && !this.precise && !this.snapPanel && !this.naming) {
         this.backToJunction();
         return true;
      } else {
         if (!(this.getFocused() instanceof EditBox)) {
            if (key == 32) {
               this.rising = true;
               return true;
            }

            if (key == 340) {
               this.leftShift = true;
            }

            if (key == 344) {
               this.rightShift = true;
            }
         }

         if (key == 258 && this.mode.equals("框选") && !(this.getFocused() instanceof EditBox) && this.inView(this.lastMouseX, this.lastMouseY)) {
            if (this.waiting) {
               return true;
            } else {
               if (this.batchToken != null) {
                  this.invalidate();
               }

               this.selectAt(this.lastMouseX, this.lastMouseY, false);
               this.init();
               return true;
            }
         } else if (this.zoning() && this.zonePanel.presets.active()) {
            if (key == 256) {
               this.zonePanel.presets.escape();
               return true;
            } else {
               return super.keyPressed(key, scan, mods);
            }
         } else if (this.zoning() && key == 256 && this.zonePanel.moving()) {
            this.zonePanel.cancelMove();
            return true;
         } else if (this.editingDecor() && key == 261) {
            this.selectedDecor.remove();
            return true;
         } else if (this.editingDecor() && key == 256) {
            this.selectedDecor.clear();
            this.init();
            return true;
         } else if (this.editingFixture() && key == 256) {
            this.leaveFixture();
            return true;
         } else if (this.naming && key == 256) {
            this.naming = false;
            this.init();
            return true;
         } else if (this.modelMenu() && key == 256) {
            this.mode = "其他设施";
            this.init();
            return true;
         } else if ((this.blockMode() || this.decorMode() || this.mode.equals("龙门架") || this.mode.equals("路内收费站")) && key == 256) {
            this.returnToFacilities();
            return true;
         } else if (this.snapPanel) {
            if (key == 256) {
               this.snapPanel = false;
               this.init();
               return true;
            } else {
               return super.keyPressed(key, scan, mods);
            }
         } else if (this.precise) {
            if (key == 256) {
               this.precise = false;
               this.init();
               return true;
            } else {
               return super.keyPressed(key, scan, mods);
            }
         } else if (this.bridgePanel) {
            if (key == 256) {
               this.bridgePanel = false;
               this.init();
               return true;
            } else {
               return super.keyPressed(key, scan, mods);
            }
         } else if (this.mode.equals("施工任务")) {
            if (key == 256) {
               this.returnToWorld();
               return true;
            } else {
               return super.keyPressed(key, scan, mods);
            }
         } else if (!this.mode.equals("节点") || this.nodeEdits.empty() || this.getFocused() instanceof EditBox || key != 256 && (!hasControlDown() || key != 90)
            )
          {
            if (key == 256 && this.start != null && !this.waiting) {
               this.reset();
               this.init();
               return true;
            } else if (this.getFocused() instanceof EditBox) {
               return super.keyPressed(key, scan, mods);
            } else if (key == 256 && this.mode.equals("边界 / 地形")) {
               this.returnToWorld();
               return true;
            } else if (key == 84) {
               this.pitch = 90.0F;
               this.updateCamera();
               this.init();
               return true;
            } else if (key == 70) {
               if (this.metro() && this.conflictAt != null) {
                  this.focusMetro(new Vec3(this.conflictAt.x(), this.conflictAt.y(), this.conflictAt.z()));
                  return true;
               } else {
                  Vec3 target = this.selectionCenter();
                  if (target == null && this.start != null) {
                     Point3 p = this.end == null ? this.start : this.start.mix(this.end, 0.5);
                     target = new Vec3(p.x(), p.y(), p.z());
                  }

                  if (target == null) {
                     target = this.pointing(this.width * 0.5, this.height * 0.5);
                  }

                  if (target != null) {
                     this.pivot = target;
                     this.updateCamera();
                  }

                  return true;
               }
            } else if (this.waiting) {
               return true;
            } else if (!this.metro() || key != 257 && key != 335) {
               if (this.metro() && key == 82) {
                  this.metroPanel.rotateExit();
                  return true;
               } else if (this.metro() && key == 261) {
                  this.metroPanel.removeSelected();
                  return true;
               } else if (!this.zoning() || key != 257 && key != 335) {
                  if (key == 257 && this.nodeReview.ready() && this.queuedDraft != null) {
                     this.submit();
                     return true;
                  } else if (!this.mode.equals("绘制") || this.rampTool || this.railMode || key != 266 && key != 267) {
                     if ((key == 257 || key == 335) && this.freeDrawing && this.start != null && this.end == null) {
                        this.finishThrough();
                        return true;
                     } else if (key == 257 && this.batchToken != null) {
                        this.submit();
                        return true;
                     } else if (!this.editingFixture() || key != 261 && (!hasControlDown() || key != 67 && key != 86)) {
                        if (key == 261 && !this.selection.isEmpty()) {
                           this.batch("delete", null);
                           return true;
                        } else if (hasControlDown() && key == 67) {
                           this.copySelection();
                           return true;
                        } else if (hasControlDown() && key == 86 && !this.clipboard.isEmpty()) {
                           CityEditor.Surface s = CityEditor.surface(this.clipboard.keySet().iterator().next());
                           Point3 p = this.pick(this.lastMouseX, this.lastMouseY);
                           if (s != null && p != null) {
                              Point3 a = s.segment().start().position();
                              this.batch("copy", new Point3(p.x() - a.x(), p.y() - a.y(), p.z() - a.z()));
                           }

                           return true;
                        } else if (key != 257 || this.end == null && this.batchToken == null) {
                           if (hasControlDown() && (key == 90 || key == 89)) {
                              this.history(key == 90);
                              return true;
                           } else {
                              return super.keyPressed(key, scan, mods);
                           }
                        } else {
                           this.submit();
                           return true;
                        }
                     } else {
                        return true;
                     }
                  } else {
                     this.applyHeight(this.referenceY() + (key == 266 ? 1 : -1) * (hasShiftDown() ? 0.25 : 1.0));
                     return true;
                  }
               } else {
                  this.zonePanel.confirm();
                  return true;
               }
            } else {
               this.metroPanel.enterKey();
               return true;
            }
         } else {
            this.cancelNodeDraft();
            return true;
         }
      }
   }

   @Override public void renderBackground(GuiGraphics graphics, int x, int y, float delta) {}

   public void render(GuiGraphics g, int x, int y, float delta) {
      if (this.mc.level != null && this.mc.player != null) {
         this.renderedScreenFrames++;
         boolean moved = x != this.lastMouseX || y != this.lastMouseY;
         if (moved) {
            this.suppressHover = false;
         }

         this.lastMouseX = x;
         this.lastMouseY = y;
         if (this.blockMode() && this.inView(x, y)) {
            this.blockTool.hover(x, y, this.width, this.height);
         } else if (!this.blockTool.lifting) {
            this.blockTool.clear();
         }

         if (this.decorMode() && !this.removingDecor && !this.rotating && (this.inView(x, y) || this.decorLifting)) {
            if (!this.decorLifting && (moved || this.decorPreview == null || this.decorHoverTick != this.mc.level.getGameTime())) {
               this.decorHoverTick = this.mc.level.getGameTime();
               Vec3 hit = this.facilityPointing(x, y);
               Point3 at = null;
               if (!this.facilitySnap && this.decorHeight != null) {
                  at = this.onPlane(x, y, this.decorHeight);
               } else if (hit != null) {
                  at = new Point3(hit.x, hit.y, hit.z);
                  if (!this.facilitySnap) {
                     this.decorHeight = at.y();
                  }
               }

               if (at == null) {
                  this.decorPreview = null;
               } else {
                  if (this.facilitySnap) {
                     Point3 contact = FacilitySurface.below(this.mc.level, at, at.y());
                     if (contact != null) {
                        at = contact;
                     }
                  }

                  if (this.decorPreview == null
                     || !this.decorPreview.foot.equals(at)
                     || this.decorPreview.rotation != this.decorRotation
                     || this.decorPreview.kind != this.decorKind) {
                     this.decorPreview = this.placementPreview(at);
                  }
               }
            }
         } else {
            this.decorPreview = null;
         }

         if (this.freeRamp.active()
            && !this.rotating
            && !this.viewportMiddleHeld
            && !this.viewportRightHeld
            && this.inView(x, y)
            && (moved || this.hoverTick != this.mc.level.getGameTime())) {
            this.hoverTick = this.mc.level.getGameTime();
            this.freeRamp.hover((double)x, (double)y);
         }

         if (this.parallelPlacement && this.lockedParallel() && !this.viewportRightHeld && !this.viewportMiddleHeld && moved && this.inView(x, y)) {
            this.updateParallel(this.onPlane(x, y, this.parallelY));
         }

         if (!this.rampTool
            && !this.railMode
            && !this.pickingParallel
            && !this.pickingHeight
            && (this.mode.equals("绘制") || this.mode.equals("收费站"))
            && this.start != null
            && this.end == null
            && !this.rotating
            && !this.suppressHover
            && this.inView(x, y)
            && (moved || this.hoverTick != this.mc.level.getGameTime())) {
            this.hoverTick = this.mc.level.getGameTime();
            Point3 next = this.pick(x, y);
            if (!Objects.equals(this.hover, next)) {
               this.hover = next;
               this.rebuild(this.hover);
            }
         }

         g.pose().pushPose();
         g.pose().scale(this.scale(), this.scale(), 1.0F);
         if (this.boxing) {
            g.fill(
               (int)(Math.min(this.boxX, this.boxEndX) / this.scale()),
               (int)(Math.min(this.boxY, this.boxEndY) / this.scale()),
               (int)(Math.max(this.boxX, this.boxEndX) / this.scale()),
               (int)(Math.max(this.boxY, this.boxEndY) / this.scale()),
               1716308188
            );
         }

         if (this.freeRamp.active()) {
            this.freeRamp.overlay(g);
         }

         if (!this.rampTool && !this.mode.equals("横截面") && !this.mode.equals("施工任务")) {
            List<Point3> points = this.draftHandles();

            for (int i = 0; i < points.size(); i++) {
               double[] xy = this.project(points.get(i));
               if (xy != null) {
                  int xx = (int)(xy[0] / this.scale());
                  int yy = (int)(xy[1] / this.scale());
                  int color = -10104595;
                  EditorStyle.box(g, xx - 5, yy - 5, 10, 10, color, -1510925);
                  if (this.rampTool) {
                     String caption = i == 0 ? "汇出点" : (i == 2 ? "汇入点" : (i >= 3 ? "点 " + (i - 2) : ""));
                     g.drawString(EditorStyle.font(), caption, xx + 7, yy - 5, color, true);
                  }
               }
            }
         }

         this.drawStoredHandles(g);
         if (this.conflictAt != null) {
            double[] xy = this.project(this.conflictAt);
            if (xy != null) {
               PoseStack pose = g.pose();
               pose.pushPose();
               pose.translate(xy[0] / this.scale(), xy[1] / this.scale(), 0.0);
               pose.mulPose(Axis.ZP.rotationDegrees(45.0F));
               g.fill(-9, -2, 9, 2, -11132889);
               g.fill(-2, -9, 2, 9, -11132889);
               g.fill(-8, -1, 8, 1, -43182);
               g.fill(-1, -8, 1, 8, -43182);
               pose.popPose();
            }
         }

         if (!this.terrainDialog && !this.crossingPreview.isEmpty()) {
            this.drawTurns(g);
         }

         if (!this.terrainDialog) {
            for (Tag entry : this.socketPreview) {
               CompoundTag item = (CompoundTag)entry;
               double[] xy = this.project(GraphStorage.point(item));
               if (xy != null) {
                  int sx = (int)(xy[0] / this.scale());
                  int sy = (int)(xy[1] / this.scale());
                  g.renderOutline(sx - 3, sy - 3, 7, 7, -10104595);
                  g.drawString(EditorStyle.font(), item.getString("Label"), sx + 6, sy - 5, -10104595, true);
               }
            }
         }

         this.renderPanels(g);
         super.render(g, (int)(x / this.scale()), (int)(y / this.scale()), delta);
         this.drawBandDrag(g);
         this.drawSlopeWarning(g);
         if (this.conflictAt != null) {
            double[] xy = this.project(this.conflictAt);
            if (xy != null && Math.hypot(x - xy[0], y - xy[1]) <= 12.0F * this.scale()) {
               g.renderTooltip(EditorStyle.font(), EditorStyle.styled(this.status), (int)(x / this.scale()), (int)(y / this.scale()));
            }
         }

         g.pose().popPose();
      } else {
         this.mc.setScreen(null);
      }
   }

   private static double slope(Point3 a, Point3 b) {
      double horizontal = Math.hypot(b.x() - a.x(), b.z() - a.z());
      double rise = Math.abs(b.y() - a.y());
      return horizontal > 1.0E-7 ? rise / horizontal : (rise > 1.0E-7 ? Double.POSITIVE_INFINITY : 0.0);
   }

   private static double maximumSlope(RoadRibbon ribbon, CrossSection profile) {
      double result = 0.0;
      List<RoadRibbon.Station> rows = ribbon.stations();
      double lateral = -profile.width() / 2.0;
      boolean measured = false;

      for (CrossSection.Band band : profile.bands()) {
         double center = lateral + band.width() / 2.0;
         lateral += band.width();
         if (band.kind() == CrossSection.Kind.MOTOR || band.kind() == CrossSection.Kind.BUS || band.kind() == CrossSection.Kind.CYCLE) {
            measured = true;
            Point3 previous = ribbon.band(rows.get(0), center).at(center);

            for (int i = 1; i < rows.size(); i++) {
               Point3 next = ribbon.band(rows.get(i), center).at(center);
               result = Math.max(result, slope(previous, next));
               previous = next;
            }
         }
      }

      if (!measured) {
         for (int i = 1; i < rows.size(); i++) {
            result = Math.max(result, slope(rows.get(i - 1).center(), rows.get(i).center()));
         }
      }

      return result;
   }

   private static EditorScreen.SlopeWarning slopeWarning(RoadRibbon ribbon, CrossSection profile) {
      double recommended = profile.roadClass() == CrossSection.RoadClass.ORDINARY ? 0.2 : 0.15;
      double actual = maximumSlope(ribbon, profile);
      String text = actual <= recommended + 1.0E-7
         ? ""
         : (Double.isFinite(actual) ? String.format(Locale.ROOT, "坡度过陡：%.1f%%（建议 ≤ %.0f%%）", actual * 100.0, recommended * 100.0) : "坡度过陡：存在近乎竖直的路段");
      return new EditorScreen.SlopeWarning(actual / recommended, text);
   }

   private EditorScreen.SlopeWarning steepest(EditorScreen.SlopeWarning previous, Collection<CityEditor.Surface> surfaces) {
      for (CityEditor.Surface surface : surfaces) {
         EditorScreen.SlopeWarning next = this.slopeWarnings.computeIfAbsent(surface, s -> slopeWarning(s.ribbon(), s.segment().edge().profile()));
         if (previous == null || next.severity() > previous.severity()) {
            previous = next;
         }
      }

      return previous;
   }

   private void drawSlopeWarning(GuiGraphics g) {
      if (!this.terrainDialog && !this.mode.equals("施工任务") && !this.mode.equals("横截面")) {
         EditorScreen.SlopeWarning warning = this.steepest(
            this.steepest(this.steepest(this.steepest(null, this.interchangePreview), this.lanePreviewRoads.values()), this.staged.values()),
            this.extraRailPreviews
         );
         if (warning == null && this.draft != null) {
            CrossSection profile = this.draftProfile();
            if (this.slopeDraft != this.draft || this.slopeProfile != profile) {
               this.slopeDraft = this.draft;
               this.slopeProfile = profile;
               this.draftSlopeWarning = slopeWarning(this.draft, profile);
            }

            warning = this.draftSlopeWarning;
         }

         if (warning != null && !warning.text().isEmpty()) {
            int x = 12;
            int width = Math.min(Math.min(440, this.right() - x - 12), EditorStyle.font().width(warning.text()) + 20);
            if (width >= 35) {
               List<FormattedCharSequence> lines = EditorStyle.font().split(Component.literal(warning.text()), width - 20);
               int rows = Math.min(3, lines.size());
               int height = 14 + rows * 13;
               int bottom = this.drawingHud() && this.noticeTop < 454 ? this.noticeTop - 5 : 453;
               int top = bottom - height;
               EditorStyle.box(g, x, top, width, height, -182966225, -1793452);

               for (int i = 0; i < rows; i++) {
                  g.drawString(EditorStyle.font(), lines.get(i), x + 10, top + 7 + i * 13, -17301, false);
               }

               if (this.drawingHud()) {
                  this.noticeLeft = x;
                  this.noticeRight = Math.max(this.noticeRight, x + width);
                  this.noticeTop = top;
               }
            }
         }
      }
   }

   private void drawTurns(GuiGraphics g) {
      for (Tag entry : this.crossingPreview) {
         CompoundTag hub = (CompoundTag)entry;
         Point3 center = GraphStorage.point(hub);
         double[] anchor = this.project(center);
         if (anchor != null) {
            for (Tag item : hub.getList("Turns", 10)) {
               CompoundTag t = (CompoundTag)item;
               Point3 a = GraphStorage.point(t.getCompound("From"));
               Point3 b = GraphStorage.point(t.getCompound("To"));
               double[] old = this.project(a);
               if (old != null) {
                  String turn = t.getString("Move");

                  int color = switch (turn) {
                     case "左转" -> -1528733;
                     case "右转" -> -9251938;
                     default -> -10104595;
                  };

                  for (int k = 1; k <= 10; k++) {
                     double f = k * 0.1;
                     double[] xy = this.project(a.mix(center, f).mix(center.mix(b, f), f));
                     if (xy != null) {
                        PoseStack pose = g.pose();
                        pose.pushPose();
                        pose.translate(old[0] / this.scale(), old[1] / this.scale(), 0.0);
                        pose.mulPose(Axis.ZP.rotation((float)Math.atan2(xy[1] - old[1], xy[0] - old[0])));
                        g.fill(0, -1, Math.max(1, (int)Math.ceil(Math.hypot(xy[0] - old[0], xy[1] - old[1]) / this.scale())), 1, color);
                        pose.popPose();
                        old = xy;
                     }
                  }
               }
            }
         }
      }
   }

   public void removed() {
      if (this.mc.level == this.camera.level() && this.mc.player != null) {
         this.metroPanel.stash(this.mc.player.getUUID());
      }

      this.bodyLease.close();
      this.freeRamp.reset();
      this.cancelTemplatePreview();
      this.slopeWarnings.clear();
      this.boundaryPanel.clearMap();
      this.interchangePreview.forEach(CityEditor::release);
      this.interchangePreview.clear();
      if (this.interchangePreviewIndex != null) {
         this.interchangePreviewIndex.close();
      }

      this.interchangePreviewIndex = null;
      this.interchangePreviewHubs.clear();
      this.clearLanePreview();
      this.staged.values().forEach(CityEditor::release);
      this.staged.clear();
      UUID nodeDraft = this.nodeReview.abandon();
      this.awaitingCameraChunks = false;
      this.viewRequest = null;
      this.sentCenter = Long.MIN_VALUE;
      if (this.mc.getConnection() != null) {
         CompoundTag view = EditorNetwork.message("cameraView");
         view.putBoolean("Close", true);
         EditorNetwork.send(view);
         CompoundTag cancel = EditorNetwork.message("cancel");
         if (nodeDraft != null) {
            cancel.putUUID("NodeDraft", nodeDraft);
         }

         EditorNetwork.send(cancel);
      }

      this.mc.setCameraEntity((Entity)(this.previous == null ? this.mc.player : this.previous));
      this.mc.options.setCameraType(this.oldView);
      this.mc.options.hideGui = this.oldHud;
      this.draft = null;
   }

   private final class FreeRampEditor {
      private final FreeRampSession state = new FreeRampSession();
      private RoadGraph graph = new RoadGraph();
      private RoadGraph localSolveGraph;
      private UUID localSolveAlignment;
      private UUID installedAlignment;
      private RoadGraph endpointGraph;
      private UUID endpointAlignment;
      private FreeRampEndpointPicking.Index endpointIndex;
      private boolean occupiedEndpoint;
      private final Map<UUID, Long> versions = new LinkedHashMap<>();
      private FreeRampGeometry.Result solved;
      private RoadRibbon solvedRibbon;
      private List<Point3> displayWaypoints = List.of();
      private List<Point3> insertionHandles = List.of();
      private List<EditorScreen.FreeRampEditor.GuideLine> goreOutline = List.of();
      private List<EditorScreen.FreeRampEditor.GuideLabel> terminalLabels = List.of();
      private FreeRampDraft requested;
      private FutureTask<Void> calculation;
      private FutureTask<Void> previewCalculation;
      private AtomicBoolean previewCancelled;
      private CompoundTag pendingPreview;
      private long pendingPreviewGeneration;
      private long previewBuildRequest = -1L;
      private long previewBuildGeneration = -1L;
      private boolean applyingPreparedPreview;
      private Button buildButton;
      private UUID planningDraft = UUID.randomUUID();
      private UUID job;
      private boolean planningRequested;
      private boolean jobReady;
      private boolean jobPaused;
      private boolean pollInFlight;
      private long pollAfter;
      private long pollSentAt;
      private long renderedPreviewRequest = -1L;
      private int renderedPreviewFrames;
      private long previewRequest = -1L;
      private long previewGeneration = -1L;
      private long previewSentAt;
      private long previewReceivedAt;
      private long previewDrawnAt;
      private int previewPolls;
      private long generation;
      private long startedGeneration;
      private long solvedGeneration = -1L;
      private long displayGeneration = -1L;
      private long lastSolve;
      private long prepareAfter;
      private int section = 2;
      private int selected = -1;
      private int drag = -1;
      private int pickingEndpoint = -1;
      private boolean heightGesture;
      private boolean dragged;
      private boolean commitWhenReady;
      private boolean startKindManual;
      private boolean terminalMenu;
      private RoadSnapping.Hit startPick;
      private double cursorLift;
      private long lastClick;
      private double lastClickX;
      private double lastClickY;
      private List<String> serverWarnings = List.of();

      private boolean active() {
         return EditorScreen.this.rampTool && EditorScreen.this.mode.equals("绘制");
      }

      private void retirePlan() {
         if (this.planningRequested && this.state.stage() != FreeRampSession.Stage.COMMITTED && EditorScreen.this.mc.getConnection() != null) {
            CompoundTag cancel = EditorNetwork.message("cancel");
            cancel.putUUID("FreeRampDraftId", this.planningDraft);
            EditorNetwork.send(cancel);
         }

         this.planningDraft = UUID.randomUUID();
         this.planningRequested = this.jobReady = this.jobPaused = this.pollInFlight = false;
         this.job = null;
         this.pollAfter = 0L;
         this.pendingPreview = null;
         if (this.previewCancelled != null) {
            this.previewCancelled.set(true);
         }

         this.previewRequest = this.previewGeneration = -1L;
         this.previewSentAt = this.previewReceivedAt = this.previewDrawnAt = 0L;
         this.previewPolls = 0;
      }

      private void reset() {
         this.retirePlan();
         this.lastClick = 0L;
         this.renderedPreviewRequest = -1L;
         this.renderedPreviewFrames = 0;
         this.generation++;
         this.state.reset();
         this.solved = null;
         this.solvedRibbon = null;
         this.displayWaypoints = this.insertionHandles = List.of();
         this.goreOutline = List.of();
         this.terminalLabels = List.of();
         this.requested = null;
         this.selected = this.drag = -1;
         this.section = 2;
         this.prepareAfter = 0L;
         this.dragged = this.commitWhenReady = this.startKindManual = false;
         this.solvedGeneration = this.displayGeneration = -1L;
         this.lastSolve = 0L;
         this.startedGeneration = this.generation;
         this.startPick = null;
         this.cursorLift = 0.0;
         this.serverWarnings = List.of();
         this.pickingEndpoint = -1;
         this.terminalMenu = false;
         this.endpointGraph = null;
         this.endpointIndex = null;
         this.endpointAlignment = null;
         this.installedAlignment = null;
         if (this.calculation != null) {
            this.calculation.cancel(true);
            this.calculation = null;
         }
      }

      private void snapshot() {
         ArrayList<RoadGraph.Segment> roads = new ArrayList<>();
         this.versions.clear();

         for (CityEditor.Surface surface : CityEditor.surfaces()) {
            roads.add(surface.segment());
            this.versions.put(surface.segment().edge().id(), surface.version());
         }

         this.graph = RoadGraph.restore(Math.max(1, roads.size()), roads);
         this.localSolveGraph = null;
         this.localSolveAlignment = null;
      }

      private RoadGraph localGraph(UUID alignment) {
         if (this.localSolveGraph == null || !alignment.equals(this.localSolveAlignment)) {
            this.localSolveGraph = FreeRampGeometry.withoutDependents(this.graph, alignment);
            this.localSolveAlignment = alignment;
         }

         return this.localSolveGraph;
      }

      private FreeRampEndpointPicking.Index endpoints() {
         if (this.endpointIndex == null || this.endpointGraph != this.graph || !this.state.alignmentId().equals(this.endpointAlignment)) {
            this.endpointGraph = this.graph;
            this.endpointAlignment = this.state.alignmentId();
            this.endpointIndex = new FreeRampEndpointPicking.Index(this.graph, this.endpointAlignment);
         }

         return this.endpointIndex;
      }

      private void begin() {
         this.reset();
         this.snapshot();
         EditorScreen.this.profile = this.state.profile();
         EditorScreen.this.structure = this.state.structure();
         EditorScreen.this.status = "点选起点：道路车道、匝道、开放端口或空地";
      }

      private void open(FreeRampDraft value) {
         EditorScreen.this.navigate("匝道");
         this.snapshot();
         this.state.open(FreeRampPlanner.storedContinuations(this.graph, value, value));
         this.installedAlignment = value.alignmentId();
         this.startKindManual = true;
         this.sync();
         this.section = 2;
         this.changed(true);
         EditorScreen.this.status = "编辑已建匝道 · 橙色端头沿主线滑动，青色途径点自由调整";
         EditorScreen.this.init();
      }

      private void sync() {
         EditorScreen.this.profile = EditorScreen.this.drawingProfile = this.state.profile();
         EditorScreen.this.structure = this.state.structure();
         EditorScreen.this.clearance = Double.toString(this.state.clearance());
         EditorScreen.this.start = this.terminalPoint(this.state.start(), true);
         EditorScreen.this.end = this.terminalPoint(this.state.end(), false);
         EditorScreen.this.throughPoints.clear();

         for (RampWaypoint point : this.state.waypoints()) {
            EditorScreen.this.throughPoints.add(point.position());
         }

         EditorScreen.this.snapStart = EditorScreen.this.snapEnd = null;
         EditorScreen.this.startId = null;
      }

      private Point3 terminalPoint(TerminalSpec terminal, boolean first) {
         if (terminal == null) {
            return null;
         } else {
            try {
               return FreeRampGeometry.resolve(
                     terminal, this.graph, this.state.reverseFlow(), this.state.profile(), first != this.state.reverseFlow(), this.state.alignmentId()
                  )
                  .position();
            } catch (IllegalArgumentException var4) {
               return terminal.freePosition();
            }
         }
      }

      private Point3 lastPoint() {
         List<RampWaypoint> points = this.state.waypoints();
         return points.isEmpty() ? (this.state.start() == null ? null : this.state.start().freePosition()) : points.get(points.size() - 1).position();
      }

      private Point3 pickPoint(double x, double y) {
         EditorScreen.this.snapHover = null;
         this.occupiedEndpoint = false;
         Vec3 hit = EditorScreen.this.pointing(x, y);
         Point3 raw = hit == null
            ? EditorScreen.this.onPlane(x, y, this.lastPoint() == null ? EditorScreen.this.pivot.y : this.lastPoint().y())
            : new Point3(hit.x, hit.y, hit.z);
         if (raw == null) {
            return null;
         } else if (this.cursorLift != 0.0) {
            return new Point3(
               raw.x(),
               Mth.clamp(raw.y() + this.cursorLift, EditorScreen.this.mc.level.getMinBuildHeight(), EditorScreen.this.mc.level.getMaxBuildHeight() - 0.01),
               raw.z()
            );
         } else {
            FreeRampEndpointPicking.Pick pick = this.endpoints().pick(raw, 3.5, EditorScreen.this::eligible);
            EditorScreen.this.snapHover = pick.hit();
            this.occupiedEndpoint = pick.occupied();
            if (this.occupiedEndpoint && this.pickingEndpoint >= 0) {
               return raw;
            } else {
               if (EditorScreen.this.snapHover == null && this.pickingEndpoint >= 0) {
                  double best = 12.0F * EditorScreen.this.scale();
                  double depth = Double.POSITIVE_INFINITY;

                  for (FreeRampEndpointPicking.Port port : this.endpoints().ports()) {
                     if (EditorScreen.this.eligible(port.roadId())) {
                        for (Point3 handle : port.handles(this.pickingEndpoint == 0 != this.state.reverseFlow())) {
                           double[] xy = EditorScreen.this.project(handle);
                           if (xy != null) {
                              double distance = Math.hypot(x - xy[0], y - xy[1]);
                              if (distance < best || Math.abs(distance - best) < 0.1 && xy[2] < depth) {
                                 best = distance;
                                 depth = xy[2];
                                 EditorScreen.this.snapHover = port.handleHit(handle, raw);
                              }
                           }
                        }
                     }
                  }
               }

               if (EditorScreen.this.snapHover != null) {
                  return EditorScreen.this.snapHover.point();
               } else if (this.pickingEndpoint >= 0) {
                  return raw;
               } else {
                  EditorScreen.this.snapHover = ContinuousCollision.snap(
                     EditorScreen.this.mc.level,
                     raw,
                     EnumSet.of(RoadSnapping.Mode.NODE, RoadSnapping.Mode.LANE, RoadSnapping.Mode.EDGE),
                     3.5,
                     EditorScreen.this::eligible,
                     true
                  );
                  return EditorScreen.this.snapHover == null ? raw : EditorScreen.this.snapHover.point();
               }
            }
         }
      }

      private TerminalSpec terminal(RoadSnapping.Hit hit, Point3 point) {
         return FreeRampGeometry.infer(hit, point, this.lastPoint(), this.graph, this.state.alignmentId());
      }

      private boolean restrictedRoad(UUID id) {
         if (!this.state.alignmentId().equals(this.installedAlignment) && id != null) {
            CityEditor.Surface surface = CityEditor.surface(id);
            RoadGraph.Segment road = surface == null ? this.graph.segment(id) : surface.segment();
            return road != null && NewRampPolicy.restricted(road.edge().profile());
         } else {
            return false;
         }
      }

      private boolean restrictedHit() {
         if (EditorScreen.this.snapHover != null && this.restrictedRoad(EditorScreen.this.snapHover.road())) {
            EditorScreen.this.status = "道路含人行道或非机动车道，暂不能单独新建匝道";
            return true;
         } else {
            return false;
         }
      }

      private void inferStart() {
         if (!this.startKindManual && this.startPick != null && this.state.start() != null) {
            List<RampWaypoint> points = this.state.waypoints();
            Point3 next = points.isEmpty() ? (this.state.end() == null ? null : this.state.end().freePosition()) : points.get(0).position();
            if (next != null) {
               TerminalSpec inferred = FreeRampGeometry.infer(this.startPick, this.state.start().freePosition(), next, this.graph, this.state.alignmentId());
               if (inferred.kind() != this.state.start().kind()) {
                  this.state.terminal(true, this.state.start().withKind(inferred.kind()));
               }
            }
         }
      }

      private void changed(boolean validate) {
         this.pickingEndpoint = -1;
         this.terminalMenu = false;
         this.commitWhenReady = false;
         this.retirePlan();
         EditorScreen.this.invalidate();
         EditorScreen.this.waiting = false;
         this.sync();
         this.serverWarnings = List.of();
         this.goreOutline = List.of();
         this.terminalLabels = List.of();
         this.generation++;
         if (this.state.start() != null) {
            try {
               this.requested = this.state
                  .draft(
                     this.state.end() == null
                        ? this.terminal(EditorScreen.this.snapHover, EditorScreen.this.hover == null ? this.lastPoint() : EditorScreen.this.hover)
                        : this.state.end()
                  );
            } catch (NullPointerException | IllegalArgumentException var3) {
               this.requested = null;
            }
         } else {
            this.requested = null;
         }

         if (this.requested == null) {
            this.startKindManual = false;
            this.startPick = null;
            this.cursorLift = 0.0;
            EditorScreen.this.draft = null;
            this.solved = null;
            this.solvedRibbon = null;
            this.displayWaypoints = this.insertionHandles = List.of();
            this.displayGeneration = this.solvedGeneration = -1L;
            if (this.calculation != null) {
               this.calculation.cancel(true);
               this.calculation = null;
            }

            this.startedGeneration = this.generation;
         } else {
            this.immediatePreview();
         }

         if (validate && this.state.tuning()) {
            this.prepareAfter = Util.getMillis() + 100L;
         } else {
            this.prepareAfter = 0L;
         }

         this.launch();
      }

      private void hover(double x, double y) {
         if (this.pickingEndpoint >= 0) {
            EditorScreen.this.hover = this.pickPoint(x, y);
            if (!this.restrictedHit() && EditorScreen.this.status.equals("道路含人行道或非机动车道，暂不能单独新建匝道")) {
               EditorScreen.this.status = "点击青色开放端口或道路末端横断面";
            }
         } else if (this.state.stage() == FreeRampSession.Stage.PICK_START || this.state.stage() == FreeRampSession.Stage.ROUTING) {
            Point3 at = this.pickPoint(x, y);
            if (!Objects.equals(EditorScreen.this.hover, at)) {
               EditorScreen.this.hover = at;
               if (this.restrictedHit()) {
                  this.generation++;
                  this.requested = null;
                  EditorScreen.this.draft = null;
                  this.solved = null;
                  this.solvedRibbon = null;
                  this.displayGeneration = this.solvedGeneration = -1L;
               } else {
                  if (this.state.start() == null && EditorScreen.this.status.equals("道路含人行道或非机动车道，暂不能单独新建匝道")) {
                     EditorScreen.this.status = "点选起点：道路车道、匝道、开放端口或空地";
                  }

                  if (this.state.start() != null && at != null) {
                     try {
                        this.requested = this.state.draft(this.terminal(EditorScreen.this.snapHover, at));
                        this.generation++;
                        this.immediatePreview();
                        this.launch();
                     } catch (IllegalArgumentException var7) {
                        EditorScreen.this.status = var7.getMessage();
                     }
                  }
               }
            }
         }
      }

      private void immediatePreview() {
         if (this.requested != null) {
            try {
               FreeRampGeometry.Result value = FreeRampGeometry.preview(this.requested, this.localGraph(this.requested.alignmentId()));
               if (!value.curves().isEmpty()) {
                  this.solved = value;
                  this.solvedRibbon = FreeRampGeometry.ribbon(value);
                  this.displayGeneration = this.generation;
                  this.cacheHandles(this.requested);
                  EditorScreen.this.draft = this.solvedRibbon;
               }
            } catch (IllegalArgumentException var2) {
               EditorScreen.this.draft = null;
               this.solvedRibbon = null;
               this.displayGeneration = -1L;
               EditorScreen.this.status = var2.getMessage();
            }
         }
      }

      private void launch() {
         if (this.active()
            && EditorScreen.this.mc.screen == EditorScreen.this
            && this.requested != null
            && this.calculation == null
            && this.startedGeneration != this.generation) {
            FreeRampDraft input = this.requested;
            RoadGraph snapshot = this.localGraph(input.alignmentId());
            long version = this.generation;
            this.startedGeneration = version;
            this.lastSolve = Util.getMillis();
            this.calculation = new FutureTask<>(() -> {
               try {
                  FreeRampGeometry.Result result = FreeRampGeometry.solve(input, snapshot);
                  EditorScreen.this.mc.execute(() -> {
                     if (version == this.startedGeneration) {
                        this.calculation = null;
                        if (!this.active() || EditorScreen.this.mc.screen != EditorScreen.this) {
                           this.startedGeneration = -1L;
                        } else if (version != this.generation) {
                           this.launch();
                        } else {
                           this.solved = result;
                           this.solvedGeneration = this.displayGeneration = version;
                           this.solvedRibbon = result.curves().isEmpty() ? null : FreeRampGeometry.ribbon(result);
                           this.cacheHandles(input);
                           if (this.solvedRibbon != null && EditorScreen.this.batchToken == null && EditorScreen.this.lanePreviewIndex == null) {
                              EditorScreen.this.draft = this.solvedRibbon;
                           }

                           if (!result.valid() && !result.errors().isEmpty()) {
                              FreeRampGeometry.Issue issue = result.errors().get(0);
                              EditorScreen.this.conflictAt = issue.position();
                              EditorScreen.this.status = issue.message();
                           } else if (this.prepareAfter == 0L && EditorScreen.this.batchToken == null && !this.planningRequested && this.job == null) {
                              EditorScreen.this.conflictAt = null;
                              EditorScreen.this.status = this.state.tuning() ? "拖动端头和途径点微调 · 点击曲线中点加点 · Enter 建造" : "点击空地添加途径点 · 点选道路、双击或 Enter 完成";
                              if (!result.warnings().isEmpty()) {
                                 EditorScreen.this.status = EditorScreen.this.status + " · " + result.warnings().get(0).message();
                              }
                           }

                           this.refreshBuildButton();
                        }
                     }
                  });
               } catch (RuntimeException var6) {
                  EditorScreen.this.mc.execute(() -> {
                     if (version == this.startedGeneration) {
                        this.calculation = null;
                        if (this.active() && EditorScreen.this.mc.screen == EditorScreen.this) {
                           if (version == this.generation) {
                              EditorScreen.this.status = var6.getMessage() == null ? "匝道预览计算失败" : var6.getMessage();
                           }

                           this.launch();
                        } else {
                           this.startedGeneration = -1L;
                        }
                     }
                  });
               }

               return null;
            });
            Util.backgroundExecutor().execute(this.calculation);
         }
      }

      private void tick() {
         if (this.active()) {
            this.launch();
            long now = Util.getMillis();
            if (this.pollInFlight && now - this.pollSentAt >= 1500L) {
               this.pollInFlight = false;
            }

            boolean preparingCurrent = this.previewCalculation != null
               && this.previewBuildRequest == EditorScreen.this.request
               && this.previewBuildGeneration == this.generation;
            if (this.job != null
               && !this.jobReady
               && !this.jobPaused
               && !this.pollInFlight
               && !preparingCurrent
               && this.pendingPreview == null
               && now >= this.pollAfter) {
               this.pollJob("list");
            }

            if (this.prepareAfter != 0L && Util.getMillis() >= this.prepareAfter && !this.dragged && !EditorScreen.this.waiting) {
               this.prepareAfter = 0L;
               this.prepare();
            }

            this.refreshBuildButton();
         }
      }

      private void prepare() {
         if (this.state.tuning()) {
            if (!this.planningRequested || this.previewGeneration != this.generation || this.previewRequest != EditorScreen.this.request) {
               EditorScreen.this.invalidate();
               EditorScreen.this.waiting = false;
               this.prepareAfter = 0L;

               try {
                  this.snapshot();
                  NewRampPolicy.requireDraft(this.graph, this.state.draft());
                  CompoundTag msg = EditorNetwork.message("batchPrepare");
                  msg.putString("Op", "freeRamp");
                  msg.put("FreeRampDraft", FreeRampCodec.write(this.state.draft()));
                  msg.putUUID("DraftId", this.planningDraft);
                  msg.putLong("Request", EditorScreen.this.request);
                  this.planningRequested = true;
                  ListTag hosts = new ListTag();
                  ListTag selectedRoads = new ListTag();
                  HashSet<UUID> alignments = new HashSet<>();
                  alignments.add(this.state.alignmentId());
                  if (this.state.start().hostAlignmentId() != null) {
                     alignments.add(this.state.start().hostAlignmentId());
                  }

                  if (this.state.end().hostAlignmentId() != null) {
                     alignments.add(this.state.end().hostAlignmentId());
                  }

                  for (RoadGraph.Edge edge : this.graph.edges()) {
                     if (alignments.contains(edge.alignment())
                        || edge.id().equals(this.state.start().hostRoadId())
                        || edge.id().equals(this.state.end().hostRoadId())) {
                        CompoundTag row = new CompoundTag();
                        row.putUUID("Id", edge.id());
                        row.putLong("Version", this.versions.getOrDefault(edge.id(), 0L));
                        hosts.add(row);
                        if (edge.alignment().equals(this.state.alignmentId())) {
                           selectedRoads.add(row.copy());
                        }
                     }
                  }

                  msg.put("HostVersions", hosts);
                  msg.put("Selected", selectedRoads);
                  EditorScreen.this.writeTerrain(msg);
                  this.previewRequest = EditorScreen.this.request;
                  this.previewGeneration = this.generation;
                  this.previewSentAt = Util.getMillis();
                  this.previewReceivedAt = this.previewDrawnAt = 0L;
                  this.previewPolls = 0;
                  EditorNetwork.send(msg);
                  EditorScreen.this.status = "正在校验匝道与主线连接 · 可继续微调";
               } catch (IllegalArgumentException var8) {
                  this.commitWhenReady = false;
                  EditorScreen.this.status = var8.getMessage();
               }
            }
         }
      }

      private void submit() {
         if (!EditorScreen.this.waiting && this.state.tuning()) {
            if (this.solvedGeneration == this.generation && this.solved != null && !this.solved.valid()) {
               EditorScreen.this.status = this.solved.errors().get(0).message();
            } else if (this.job != null) {
               if (!this.jobReady) {
                  this.commitWhenReady = true;
                  if (!this.jobPaused) {
                     this.pollJob("list");
                  }

                  EditorScreen.this.status = this.jobPaused ? "校验未通过，修改草稿后重试" : "正在完成匝道校验，通过后建造";
               } else {
                  this.pendingPreview = null;
                  this.state.committing();
                  EditorScreen.this.waiting = true;
                  this.jobReady = false;
                  this.pollJob("build");
                  EditorScreen.this.status = "正在建造匝道";
                  EditorScreen.this.init();
               }
            } else if (EditorScreen.this.batchToken == null) {
               this.commitWhenReady = true;
               this.prepare();
            } else {
               CompoundTag msg = EditorNetwork.message("batchCommit");
               msg.putUUID("Token", EditorScreen.this.batchToken);
               msg.putLong("Request", EditorScreen.this.nextRequest());
               this.state.committing();
               EditorNetwork.send(msg);
               EditorScreen.this.batchToken = null;
               EditorScreen.this.waiting = true;
               EditorScreen.this.status = "正在建造匝道";
               EditorScreen.this.init();
            }
         }
      }

      private void pollJob(String operation) {
         if (this.job != null) {
            if (!operation.equals("list") || !this.pollInFlight) {
               CompoundTag message = EditorNetwork.message("draftJob");
               message.putString("Op", operation);
               message.putUUID("JobId", this.job);
               message.putBoolean("FreeRampPreview", true);
               message.putLong("Request", EditorScreen.this.request);
               EditorNetwork.send(message);
               if (operation.equals("list")) {
                  this.pollInFlight = true;
                  this.pollSentAt = Util.getMillis();
                  if (this.previewRequest == EditorScreen.this.request) {
                     this.previewPolls++;
                  }
               }

               this.pollAfter = Util.getMillis() + (this.state.stage() == FreeRampSession.Stage.COMMITTED ? 400 : 100);
            }
         }
      }

      private boolean receiveJob(CompoundTag tag) {
         boolean queued = tag.getBoolean("Queued") || tag.getBoolean("DraftJobReply") || tag.getBoolean("JobReply");
         boolean matching = this.job != null && tag.hasUUID("JobId") && this.job.equals(tag.getUUID("JobId"));
         if (queued && (tag.getBoolean("FreeRamp") || matching)) {
            if (tag.getLong("Request") == EditorScreen.this.request && (!tag.hasUUID("DraftId") || this.planningDraft.equals(tag.getUUID("DraftId")))) {
               if (this.job != null && tag.hasUUID("JobId") && !this.job.equals(tag.getUUID("JobId"))) {
                  return true;
               } else {
                  this.pollInFlight = false;
                  if (tag.hasUUID("JobId")) {
                     this.job = tag.getUUID("JobId");
                  }

                  if (tag.contains("ConflictAt")) {
                     EditorScreen.this.conflictAt = GraphStorage.point(tag.getCompound("ConflictAt"));
                  }

                  if (tag.getBoolean("Error") || tag.getBoolean("Paused")) {
                     EditorScreen.this.waiting = false;
                     this.jobReady = false;
                     this.jobPaused = true;
                     this.commitWhenReady = false;
                     this.state.failed();
                     EditorScreen.this.status = tag.getString(tag.getBoolean("Error") ? "Text" : "ErrorText");
                     EditorScreen.this.init();
                     return true;
                  } else if (this.state.stage() == FreeRampSession.Stage.COMMITTED && Set.of("PLAN", "REVIEW").contains(tag.getString("Phase"))) {
                     return true;
                  } else {
                     this.jobPaused = false;
                     boolean rebuildControls = false;
                     String var5 = tag.getString("Phase");
                     switch (var5) {
                        case "PLAN":
                           EditorScreen.this.waiting = false;
                           this.jobReady = false;
                           this.pollAfter = Util.getMillis() + 100L;
                           String phase = tag.getString("WorkStage");
                           EditorScreen.this.status = phase.isBlank() ? "正在校验匝道与地形" : phase;
                           if (tag.contains("BakedProgress")) {
                              if (tag.getInt("BakedProgress") > 0) {
                                 EditorScreen.this.status = EditorScreen.this.status + " · 已核对 " + tag.getInt("BakedProgress") + " 处";
                              }
                           } else if (tag.contains("TerrainProgress") && tag.getInt("TerrainProgress") > 0) {
                              EditorScreen.this.status = EditorScreen.this.status + " · 地形检查 " + tag.getInt("TerrainProgress") + " 项";
                           } else if (tag.contains("ValidationProgress") && tag.getInt("ValidationProgress") > 0) {
                              EditorScreen.this.status = EditorScreen.this.status + " · 已完成 " + tag.getInt("ValidationProgress") + " 项";
                           }

                           EditorScreen.this.status = EditorScreen.this.status + (this.commitWhenReady ? " · 通过后建造" : " · 可继续微调");
                           break;
                        case "REVIEW":
                           if (!tag.contains("LanePreviewRoads") && !tag.contains("PreviewSegments")) {
                              this.pollAfter = 0L;
                           } else {
                              EditorScreen.this.waiting = false;
                              this.jobReady = true;
                              rebuildControls = true;
                              EditorScreen.this.readLanePreview(tag);
                              EditorScreen.this.readStagedPreview(tag);
                              if (tag.contains("Removal")) {
                                 for (Tag item : tag.getList("Removal", 10)) {
                                    EditorScreen.this.removalPreview.add(((CompoundTag)item).getUUID("Id"));
                                 }
                              }

                              this.receive(tag);
                              this.cacheServerGuides();
                              if (!EditorScreen.this.staged.isEmpty() || !EditorScreen.this.lanePreviewRoads.isEmpty()) {
                                 EditorScreen.this.draft = null;
                              }

                              EditorScreen.this.status = "匝道预览已就绪 · 微调后确认建造";
                              if (!this.serverWarnings.isEmpty()) {
                                 EditorScreen.this.status = EditorScreen.this.status + " · " + this.serverWarnings.get(0);
                              }

                              if (this.commitWhenReady) {
                                 this.commitWhenReady = false;
                                 this.submit();
                              }
                           }
                           break;
                        case "BUILD":
                        case "ROLLBACK":
                           rebuildControls = !EditorScreen.this.waiting;
                           if (this.state.tuning()) {
                              this.state.committing();
                           }

                           EditorScreen.this.waiting = true;
                           this.jobReady = false;
                           this.pollAfter = Util.getMillis() + 400L;
                           if (tag.getString("Phase").equals("ROLLBACK")) {
                              EditorScreen.this.status = "正在恢复匝道施工";
                           } else {
                              String buildingStage = tag.getString("WorkStage");
                              EditorScreen.this.status = !buildingStage.isBlank() && !buildingStage.equals("正在建造") ? buildingStage : "正在建造匝道";
                              if (tag.getInt("BakedProgress") > 0) {
                                 EditorScreen.this.status = EditorScreen.this.status + " · 已核对 " + tag.getInt("BakedProgress") + " 处";
                              }
                           }
                           break;
                        case "DONE":
                           rebuildControls = true;
                           this.planningRequested = false;
                           this.job = null;
                           EditorScreen.this.waiting = false;
                           EditorScreen.this.selection.clear();
                           EditorScreen.this.reset();
                           EditorScreen.this.status = "匝道已建成 · 继续点选下一条匝道起点";
                           break;
                        case "CANCELLED":
                           rebuildControls = true;
                           this.planningRequested = false;
                           this.job = null;
                           EditorScreen.this.waiting = false;
                           this.jobReady = false;
                           this.state.failed();
                           EditorScreen.this.status = "匝道规划已取消，可继续微调";
                     }

                     if (rebuildControls) {
                        EditorScreen.this.init();
                     }

                     return true;
                  }
               }
            } else {
               return true;
            }
         } else {
            return false;
         }
      }

      private void receive(CompoundTag tag) {
         if (this.active()) {
            if (tag.getBoolean("Error")) {
               this.commitWhenReady = false;
               this.pollInFlight = false;
               this.jobPaused = this.job != null;
               this.planningRequested = false;
               this.state.failed();
               this.refreshBuildButton();
            } else {
               if (tag.getLong("Request") == this.previewRequest
                  && this.generation == this.previewGeneration
                  && this.previewReceivedAt == 0L
                  && tag.contains("LanePreviewRoads")
                  && !EditorScreen.this.lanePreviewRoads.isEmpty()) {
                  this.previewReceivedAt = Util.getMillis();
               }

               if (tag.contains("FreeRampDraft") && this.drag < 0 && this.previewGeneration == this.generation && tag.getLong("Request") == this.previewRequest
                  )
                {
                  this.state.refreshPreview(FreeRampCodec.read(tag.getCompound("FreeRampDraft")));
                  this.sync();
               }

               if (tag.contains("FreeRampWarnings")) {
                  this.serverWarnings = tag.getList("FreeRampWarnings", 8).stream().<String>map(Tag::getAsString).toList();
               }

               if (tag.hasUUID("BatchToken")) {
                  EditorScreen.this.status = "匝道预览已就绪 · 微调后确认建造";
                  if (!EditorScreen.this.staged.isEmpty() || !EditorScreen.this.lanePreviewRoads.isEmpty()) {
                     EditorScreen.this.draft = null;
                  }

                  this.cacheServerGuides();
                  if (!this.serverWarnings.isEmpty()) {
                     EditorScreen.this.status = EditorScreen.this.status + " · " + this.serverWarnings.get(0);
                  }

                  if (this.commitWhenReady) {
                     this.commitWhenReady = false;
                     this.submit();
                  }
               }
            }
         }
      }

      private boolean click(double x, double y, int button) {
         if (EditorScreen.this.waiting || button != 0) {
            return true;
         } else if (this.pickingEndpoint >= 0) {
            return this.pickContinuation(x, y);
         } else {
            if (this.terminalMenu) {
               this.terminalMenu = false;
               EditorScreen.this.init();
            }

            if (this.state.tuning()) {
               this.heightGesture = Screen.hasControlDown();
               this.drag = this.nearest(x, y);
               this.dragged = false;
               if (this.drag >= 0) {
                  this.state.beginGesture();
               }

               if (this.drag >= 2) {
                  this.selected = this.drag - 2;
                  EditorScreen.this.init();
                  return true;
               } else if (this.drag >= 0) {
                  this.section = this.drag;
                  EditorScreen.this.init();
                  return true;
               } else {
                  int slot = this.midpointAt(x, y);
                  if (slot >= 0) {
                     Point3 point = this.midpoint(slot);
                     this.state.beginGesture();
                     this.state.insert(slot, new RampWaypoint(point, ElevationMode.AUTO, 1.0));
                     this.selected = slot;
                     this.drag = slot + 2;
                     this.changed(true);
                     EditorScreen.this.init();
                     return true;
                  } else {
                     EditorScreen.this.status = "拖动橙色端头或青色途径点 · 点击曲线中的 ＋ 添加途径点";
                     return true;
                  }
               }
            } else {
               Point3 at = this.pickPoint(x, y);
               if (at == null) {
                  EditorScreen.this.status = "光标没有可用落点，调整视角后重试";
                  return true;
               } else if (this.restrictedHit()) {
                  return true;
               } else {
                  try {
                     if (this.state.stage() == FreeRampSession.Stage.PICK_START) {
                        this.snapshot();
                        this.startPick = EditorScreen.this.snapHover;
                        this.state.begin(this.terminal(EditorScreen.this.snapHover, at));
                        this.cursorLift = 0.0;
                        this.changed(false);
                        EditorScreen.this.status = "点击空地添加途径点 · 点击目标道路或双击结束";
                        EditorScreen.this.init();
                        return true;
                     } else if (this.state.stage() != FreeRampSession.Stage.ROUTING) {
                        return true;
                     } else {
                        long now = Util.getMillis();
                        boolean twice = now - this.lastClick < 300L && Math.hypot(x - this.lastClickX, y - this.lastClickY) < 5.0F * EditorScreen.this.scale();
                        if (twice && !this.state.waypoints().isEmpty()) {
                           this.state.editGesture(() -> {
                              this.state.finishLast(this.waypointPoint(this.state.waypoints().size() - 1));
                              this.inferStart();
                           });
                           this.cursorLift = 0.0;
                           this.changed(true);
                           EditorScreen.this.init();
                           return true;
                        } else if (EditorScreen.this.snapHover != null && EditorScreen.this.snapHover.road() != null) {
                           this.state.editGesture(() -> {
                              this.state.finish(this.terminal(EditorScreen.this.snapHover, at));
                              this.inferStart();
                           });
                           this.cursorLift = 0.0;
                           this.changed(true);
                           EditorScreen.this.init();
                           return true;
                        } else if (this.lastPoint() != null && this.lastPoint().distance(at) < 0.001) {
                           return true;
                        } else {
                           this.state.editGesture(() -> {
                              this.state.append(new RampWaypoint(at, this.cursorLift == 0.0 ? ElevationMode.AUTO : ElevationMode.LOCKED_Y, 1.0));
                              this.inferStart();
                           });
                           this.lastClick = now;
                           this.lastClickX = x;
                           this.lastClickY = y;
                           this.cursorLift = 0.0;
                           this.changed(false);
                           EditorScreen.this.init();
                           return true;
                        }
                     }
                  } catch (IllegalArgumentException var10) {
                     EditorScreen.this.status = var10.getMessage();
                     return true;
                  }
               }
            }
         }
      }

      private boolean drag(double x, double y, int button, double dx, double dy) {
         if (button == 0 && this.drag >= 0 && this.state.tuning() && !EditorScreen.this.waiting) {
            Point3 old = this.handlePoint(this.drag);
            if (old == null) {
               return true;
            } else {
               boolean vertical = Screen.hasControlDown() && (this.drag < 2 || this.heightGesture);
               if (vertical && dy == 0.0) {
                  return true;
               } else {
                  Point3 next = vertical
                     ? new Point3(
                        old.x(),
                        Mth.clamp(
                           old.y() - dy * EditorScreen.this.zoom / EditorScreen.this.height,
                           EditorScreen.this.mc.level.getMinBuildHeight(),
                           EditorScreen.this.mc.level.getMaxBuildHeight() - 0.01
                        ),
                        old.z()
                     )
                     : EditorScreen.this.onPlane(x, y, old.y());
                  if (next != null && !next.equals(old)) {
                     try {
                        if (this.drag < 2) {
                           TerminalSpec terminal = this.drag == 0 ? this.state.start() : this.state.end();
                           if (terminal.snapNodeId() != null) {
                              EditorScreen.this.status = "续接端头固定在道路末端；打开此端的接头方式可重选开放端口或改为自由端点";
                              return true;
                           }

                           if (terminal.kind() != TerminalKind.FREE_NODE && vertical) {
                              EditorScreen.this.status = "连接端头继承主线标高；拖动中间途径点调整坡度";
                              return true;
                           }

                           this.state
                              .terminal(
                                 this.drag == 0,
                                 terminal.hostRoadId() != null && terminal.kind() != TerminalKind.FREE_NODE
                                    ? FreeRampGeometry.moveTerminal(terminal, next, this.graph)
                                    : FreeRampSession.free(next)
                              );
                        } else {
                           int index = this.drag - 2;
                           RampWaypoint point = this.state.waypoints().get(index);
                           this.state.waypoint(index, vertical ? point.withPosition(next, true) : point.movedXZ(next));
                        }

                        this.dragged = true;
                        this.changed(false);
                        return true;
                     } catch (IllegalArgumentException var15) {
                        EditorScreen.this.status = var15.getMessage();
                        return true;
                     }
                  } else {
                     return true;
                  }
               }
            }
         } else {
            return false;
         }
      }

      private boolean release(double x, double y, int button) {
         if (button == 0 && this.drag >= 0) {
            this.state.endGesture();
            this.drag = -1;
            boolean update = this.dragged;
            this.dragged = false;
            if (update) {
               this.changed(true);
            }

            EditorScreen.this.init();
            return true;
         } else {
            return false;
         }
      }

      private void back() {
         if (this.pickingEndpoint >= 0 || this.terminalMenu) {
            this.pickingEndpoint = -1;
            this.terminalMenu = false;
            EditorScreen.this.status = "已返回端头编辑";
            EditorScreen.this.init();
         } else if (!EditorScreen.this.waiting) {
            this.lastClick = 0L;
            this.state.back();
            this.selected = Math.min(this.selected, this.state.waypoints().size() - 1);
            this.changed(false);
            EditorScreen.this.status = this.state.stage() == FreeRampSession.Stage.PICK_START ? "点选新的匝道起点" : "继续绘制 · 右键撤回上一个途径点";
            EditorScreen.this.init();
         }
      }

      private void finish() {
         if (this.pickingEndpoint >= 0) {
            EditorScreen.this.status = "请先选择一个开放道路端口，或按 Esc 退出端口选择";
         } else if (this.terminalMenu) {
            this.terminalMenu = false;
            EditorScreen.this.init();
         } else {
            try {
               if (this.state.stage() == FreeRampSession.Stage.ROUTING) {
                  if (this.state.waypoints().isEmpty() && this.restrictedHit()) {
                     return;
                  }

                  this.state.editGesture(() -> {
                     if (!this.state.waypoints().isEmpty()) {
                        this.state.finishLast(this.waypointPoint(this.state.waypoints().size() - 1));
                     } else {
                        if (EditorScreen.this.hover == null || this.lastPoint() == null || !(this.lastPoint().distance(EditorScreen.this.hover) > 0.01)) {
                           throw new IllegalArgumentException("请先点击终点或添加一个途径点");
                        }

                        this.state.finish(this.terminal(EditorScreen.this.snapHover, EditorScreen.this.hover));
                     }

                     this.inferStart();
                  });
                  this.changed(true);
                  EditorScreen.this.init();
               } else if (this.state.tuning()) {
                  this.submit();
               }
            } catch (IllegalArgumentException var2) {
               EditorScreen.this.status = var2.getMessage();
            }
         }
      }

      private boolean key(int key) {
         if (key != 256 && key != 259 || this.pickingEndpoint < 0 && !this.terminalMenu) {
            if (Screen.hasControlDown() && (key == 90 || key == 89)) {
               if (key == 90 ? !this.state.undo() : !this.state.redo()) {
                  return this.state.start() != null;
               } else {
                  this.selected = -1;
                  this.changed(this.state.tuning());
                  EditorScreen.this.init();
                  return true;
               }
            } else if (key == 256 && this.state.stage() == FreeRampSession.Stage.PICK_START) {
               return false;
            } else if (key == 256 || key == 259) {
               this.back();
               return true;
            } else if (key == 257 || key == 335) {
               this.finish();
               return true;
            } else if (key == 261) {
               if (this.selected >= 0) {
                  this.state.remove(this.selected);
                  this.selected = Math.min(this.selected, this.state.waypoints().size() - 1);
                  this.changed(true);
                  EditorScreen.this.init();
               }

               return true;
            } else if (key != 266 && key != 267) {
               return false;
            } else {
               this.lift(key == 266 ? 1 : -1, 1.0);
               return true;
            }
         } else {
            this.back();
            return true;
         }
      }

      private void lift(int sign, double step) {
         if (this.state.tuning() && this.selected >= 0) {
            RampWaypoint old = this.state.waypoints().get(this.selected);
            Point3 p = this.waypointPoint(this.selected);
            double heightY = Mth.clamp(
               p.y() + sign * step, EditorScreen.this.mc.level.getMinBuildHeight(), EditorScreen.this.mc.level.getMaxBuildHeight() - 0.01
            );
            this.state.waypoint(this.selected, old.withPosition(new Point3(p.x(), heightY, p.z()), true));
            this.changed(true);
         } else if (this.state.stage() == FreeRampSession.Stage.ROUTING || this.state.stage() == FreeRampSession.Stage.PICK_START) {
            this.cursorLift += sign * step;
            EditorScreen.this.hover = null;
            this.hover(EditorScreen.this.lastMouseX, EditorScreen.this.lastMouseY);
            EditorScreen.this.status = String.format(Locale.ROOT, "当前点高度偏移 %+.2f m · 点击后锁定此点标高", this.cursorLift);
         }

         EditorScreen.this.init();
      }

      private Point3 waypointPoint(int index) {
         RampWaypoint point = this.state.waypoints().get(index);
         if (this.displayGeneration == this.generation && index < this.displayWaypoints.size()) {
            return this.displayWaypoints.get(index);
         } else {
            if (point.elevationMode() == ElevationMode.RELATIVE) {
               Point3 p = point.position();

               try {
                  return new Point3(
                     p.x(), p.y() + FreeRampGeometry.baselineAt(this.state.end() == null ? this.requested : this.state.draft(), p, this.graph), p.z()
                  );
               } catch (NullPointerException | IllegalArgumentException var5) {
               }
            }

            return point.position();
         }
      }

      private void cacheHandles(FreeRampDraft input) {
         if (this.solvedRibbon == null) {
            this.displayWaypoints = this.insertionHandles = List.of();
         } else {
            ArrayList<Point3> points = new ArrayList<>();
            ArrayList<Double> meters = new ArrayList<>();
            meters.add(0.0);
            double previous = 0.0;

            for (RampWaypoint point : input.waypoints()) {
               double best = Double.POSITIVE_INFINITY;
               double meter = previous;

               for (RoadRibbon.Station row : this.solvedRibbon.stations()) {
                  if (row.length() >= previous) {
                     double distance = Math.hypot(row.center().x() - point.position().x(), row.center().z() - point.position().z());
                     if (distance < best) {
                        best = distance;
                        meter = row.length();
                     }
                  }
               }

               Point3 at = this.solvedRibbon.station(meter).center();
               points.add(new Point3(point.position().x(), at.y(), point.position().z()));
               meters.add(meter);
               previous = meter;
            }

            meters.add(this.solvedRibbon.length());
            ArrayList<Point3> midpoints = new ArrayList<>();

            for (int i = 1; i < meters.size(); i++) {
               midpoints.add(this.solvedRibbon.station((meters.get(i - 1) + meters.get(i)) / 2.0).center());
            }

            this.displayWaypoints = List.copyOf(points);
            this.insertionHandles = List.copyOf(midpoints);
         }
      }

      private void cacheServerGuides() {
         if (!this.applyingPreparedPreview) {
            EditorScreen.FreeRampEditor.GuideCache guides = this.serverGuides(
               EditorScreen.this.staged, EditorScreen.this.lanePreviewRoads, EditorScreen.this.lanePreviewIndex, this.state.alignmentId()
            );
            this.goreOutline = guides.outline();
            this.terminalLabels = guides.labels();
         }
      }

      private EditorScreen.FreeRampEditor.GuideCache serverGuides(
         Map<UUID, CityEditor.Surface> stageRoads, Map<UUID, CityEditor.Surface> laneRoads, SpatialRoads index, UUID alignment
      ) {
         ArrayList<EditorScreen.FreeRampEditor.GuideLabel> labels = new ArrayList<>();
         LinkedHashMap<Set<Point3>, Integer> boundary = new LinkedHashMap<>();
         HashSet<Set<Point3>> triangles = new HashSet<>();
         HashSet<String> uniqueLabels = new HashSet<>();

         for (CityEditor.Surface surface : stageRoads.values()) {
            RoadGraph.Segment road = surface.segment();
            RoadRibbon ribbon = surface.ribbon();

            for (LaneTapers.Span taper : road.edge().tapers()) {
               if (Math.abs(taper.begin() - taper.end()) > 1.0E-7) {
                  for (boolean start : new boolean[]{true, false}) {
                     double fraction = start ? taper.begin() : taper.end();
                     if (!(Math.abs(fraction) > 1.0E-6) || !(Math.abs(fraction - 1.0) > 1.0E-6)) {
                        String key = taper.id() + "/" + fraction;
                        if (uniqueLabels.add(key)) {
                           labels.add(
                              new EditorScreen.FreeRampEditor.GuideLabel(
                                 ribbon.station(start ? taper.from() : taper.to()).center(), fraction < 0.5 ? "渐变起点" : "渐变终点"
                              )
                           );
                        }
                     }
                  }
               }
            }

            if (index != null && road.edge().alignment().equals(alignment)) {
               for (RoadEnvelope.Deck face : index.goreMasks(road.edge().id())) {
                  if (!face.a().equals(face.b()) && !face.b().equals(face.c()) && !face.c().equals(face.a())) {
                     Set<Point3> vertices = Set.of(face.a(), face.b(), face.c());
                     if (triangles.add(vertices)) {
                        for (Point3[] pair : List.of(new Point3[]{face.a(), face.b()}, new Point3[]{face.b(), face.c()}, new Point3[]{face.c(), face.a()})) {
                           if (!(pair[0].distance(pair[1]) < 1.0E-7)) {
                              boundary.merge(Set.of(pair[0], pair[1]), 1, Integer::sum);
                           }
                        }
                     }
                  }
               }
            }
         }

         LinkedHashMap<UUID, RoadGraph.Segment> previewRoads = new LinkedHashMap<>();

         for (CityEditor.Surface surface : laneRoads.values()) {
            previewRoads.put(surface.segment().edge().id(), surface.segment());
         }

         for (CityEditor.Surface surface : stageRoads.values()) {
            previewRoads.put(surface.segment().edge().id(), surface.segment());
         }

         for (RampMouths.Mouth mouth : RampMouths.layout(previewRoads.values()).mouths()) {
            if (mouth.ramp().pieces().get(0).edge().alignment().equals(alignment)) {
               RoadRibbon.Station ramp = mouth.rampAt(mouth.nose());
               RoadRibbon.Station host = mouth.hostAt(mouth.nose());
               double toward = (host.center().x() - ramp.center().x()) * ramp.rightX() + (host.center().z() - ramp.center().z()) * ramp.rightZ() > 0.0
                  ? 1.0
                  : -1.0;
               labels.add(
                  new EditorScreen.FreeRampEditor.GuideLabel(ramp.at(toward * mouth.ramp().profile().width() / 2.0), mouth.start() ? "A 鼻端分离点" : "B 鼻端分离点")
               );
            }
         }

         ArrayList<EditorScreen.FreeRampEditor.GuideLine> outline = new ArrayList<>();
         boundary.forEach((edge, count) -> {
            if (count == 1) {
               Iterator<Point3> ends = edge.iterator();
               outline.add(new EditorScreen.FreeRampEditor.GuideLine(ends.next(), ends.next()));
            }
         });
         return new EditorScreen.FreeRampEditor.GuideCache(List.copyOf(outline), List.copyOf(labels));
      }

      private boolean stageServerPreview(CompoundTag tag) {
         if (!this.applyingPreparedPreview
            && tag.getLong("Request") == EditorScreen.this.request
            && (tag.hasUUID("BatchToken") || tag.getString("Phase").equals("REVIEW"))
            && (tag.contains("LanePreviewRoads") || tag.contains("PreviewSegments"))) {
            if (tag.hasUUID("DraftId") && !this.planningDraft.equals(tag.getUUID("DraftId"))) {
               return true;
            } else if (tag.getBoolean("Error") || tag.getBoolean("Paused")) {
               return false;
            } else if (this.state.tuning() && !this.jobReady && (this.job == null || !tag.hasUUID("JobId") || this.job.equals(tag.getUUID("JobId")))) {
               if (this.previewCalculation != null && this.previewBuildRequest == EditorScreen.this.request && this.previewBuildGeneration == this.generation) {
                  return true;
               } else if (this.pendingPreview != null
                  && this.pendingPreview.getLong("Request") == EditorScreen.this.request
                  && this.pendingPreviewGeneration == this.generation) {
                  return true;
               } else {
                  this.pollInFlight = false;
                  this.pendingPreview = tag.copy();
                  this.pendingPreviewGeneration = this.generation;
                  EditorScreen.this.status = "校验通过 · 正在准备完整预览";
                  this.launchPreviewBuild();
                  return true;
               }
            } else {
               return true;
            }
         } else {
            return false;
         }
      }

      private void launchPreviewBuild() {
         if (this.previewCalculation == null && this.pendingPreview != null) {
            if (this.active() && EditorScreen.this.mc.screen == EditorScreen.this && this.state.tuning()) {
               CompoundTag input = this.pendingPreview;
               long version = this.pendingPreviewGeneration;
               long replyRequest = input.getLong("Request");
               UUID alignment = this.state.alignmentId();
               this.pendingPreview = null;
               this.previewBuildRequest = replyRequest;
               this.previewBuildGeneration = version;
               AtomicBoolean cancelled = new AtomicBoolean();
               this.previewCancelled = cancelled;
               this.previewCalculation = new FutureTask<>(
                  () -> {
                     SpatialRoads index = new SpatialRoads();

                     try {
                        LinkedHashMap<UUID, RoadGraph.Segment> all = new LinkedHashMap<>();
                        LinkedHashMap<UUID, CityEditor.Surface> visible = new LinkedHashMap<>();

                        for (Tag item : input.getList("LanePreviewContext", 10)) {
                           if (cancelled.get()) {
                              throw new CancellationException();
                           }

                           RoadGraph.Segment road = GraphStorage.readSegment((CompoundTag)item);
                           all.put(road.edge().id(), road);
                        }

                        for (Tag item : input.getList("LanePreviewRoads", 10)) {
                           if (cancelled.get()) {
                              throw new CancellationException();
                           }

                           RoadGraph.Segment road = GraphStorage.readSegment((CompoundTag)item);
                           all.put(road.edge().id(), road);
                           visible.put(road.edge().id(), new CityEditor.Surface(road, road.ribbon(), 0L));
                        }

                        index.installAll(all.values());

                        for (CityEditor.Surface surface : visible.values()) {
                           if (cancelled.get()) {
                              throw new CancellationException();
                           }

                           surface.interchangeGeometry(index);
                        }

                        LinkedHashMap<UUID, CityEditor.Surface> stages = new LinkedHashMap<>();
                        LinkedHashMap<UUID, List<RoadFixtures.Part>> fixtures = new LinkedHashMap<>();

                        for (Tag item : input.getList("PreviewSegments", 10)) {
                           if (cancelled.get()) {
                              throw new CancellationException();
                           }

                           RoadGraph.Segment road = GraphStorage.readSegment((CompoundTag)item);
                           UUID id = road.edge().id();
                           CityEditor.Surface surface = visible.get(id);
                           if (surface == null || !surface.segment().equals(road)) {
                              surface = new CityEditor.Surface(road, road.ribbon(), 0L);
                           }

                           stages.put(id, surface);
                           fixtures.put(id, all.containsKey(id) ? index.fixtures(id) : surface.previewParts());
                        }

                        if (cancelled.get()) {
                           throw new CancellationException();
                        }

                        EditorScreen.FreeRampEditor.GuideCache guides = this.serverGuides(stages, visible, index, alignment);
                        EditorScreen.FreeRampEditor.PreparedPreview prepared = new EditorScreen.FreeRampEditor.PreparedPreview(
                           index, visible, stages, fixtures, guides.outline(), guides.labels()
                        );
                        EditorScreen.this.mc
                           .execute(
                              () -> {
                                 this.previewCalculation = null;
                                 this.previewCancelled = null;
                                 this.previewBuildRequest = this.previewBuildGeneration = -1L;
                                 if (!cancelled.get()
                                    && this.active()
                                    && EditorScreen.this.mc.screen == EditorScreen.this
                                    && this.state.tuning()
                                    && replyRequest == EditorScreen.this.request
                                    && version == this.generation
                                    && (this.job == null || !input.hasUUID("JobId") || this.job.equals(input.getUUID("JobId")))) {
                                    EditorScreen.this.clearLanePreview();
                                    EditorScreen.this.staged.values().forEach(CityEditor::release);
                                    EditorScreen.this.staged.clear();
                                    EditorScreen.this.stagedFixtures.clear();
                                    EditorScreen.this.lanePreviewIndex = prepared.index();
                                    EditorScreen.this.lanePreviewRoads.putAll(prepared.roads());
                                    EditorScreen.this.staged.putAll(prepared.staged());
                                    EditorScreen.this.stagedFixtures.putAll(prepared.fixtures());
                                    this.goreOutline = prepared.outline();
                                    this.terminalLabels = prepared.labels();
                                    this.applyingPreparedPreview = true;

                                    try {
                                       EditorScreen.this.receive(input);
                                    } finally {
                                       this.applyingPreparedPreview = false;
                                    }

                                    this.launchPreviewBuild();
                                 } else {
                                    prepared.index().close();
                                    this.launchPreviewBuild();
                                 }
                              }
                           );
                     } catch (RuntimeException var18) {
                        index.close();
                        EditorScreen.this.mc
                           .execute(
                              () -> {
                                 this.previewCalculation = null;
                                 this.previewCancelled = null;
                                 this.previewBuildRequest = this.previewBuildGeneration = -1L;
                                 if (!cancelled.get()
                                    && this.active()
                                    && EditorScreen.this.mc.screen == EditorScreen.this
                                    && replyRequest == EditorScreen.this.request
                                    && version == this.generation) {
                                    EditorScreen.this.waiting = this.jobReady = this.pollInFlight = this.commitWhenReady = this.planningRequested = false;
                                    this.jobPaused = true;
                                    this.state.failed();
                                    EditorScreen.this.status = "完整预览生成失败：" + Objects.toString(var18.getMessage(), var18.getClass().getSimpleName());
                                    this.refreshBuildButton();
                                 }

                                 this.launchPreviewBuild();
                              }
                           );
                     }

                     return null;
                  }
               );
               Util.backgroundExecutor().execute(this.previewCalculation);
            } else {
               this.pendingPreview = null;
            }
         }
      }

      private Point3 handlePoint(int at) {
         if (at >= 2) {
            return this.waypointPoint(at - 2);
         } else {
            if (this.displayGeneration == this.generation && this.solved != null) {
               FreeRampGeometry.ResolvedTerminal resolved = at == 0 ? this.solved.start() : this.solved.end();
               if (resolved != null) {
                  return resolved.position();
               }
            }

            TerminalSpec terminal = at == 0 ? this.state.start() : this.state.end();
            if (terminal != null) {
               return at == 0 ? EditorScreen.this.start : EditorScreen.this.end;
            } else {
               return at == 1 && this.state.stage() == FreeRampSession.Stage.ROUTING ? EditorScreen.this.hover : null;
            }
         }
      }

      private int nearest(double x, double y) {
         double best = 12.0F * EditorScreen.this.scale();
         int result = -1;

         for (int i = 0; i < 2 + this.state.waypoints().size(); i++) {
            double[] xy = EditorScreen.this.project(this.handlePoint(i));
            if (xy != null) {
               double d = Math.hypot(x - xy[0], y - xy[1]);
               if (d < best) {
                  best = d;
                  result = i;
               }
            }
         }

         return result;
      }

      private Point3 midpoint(int slot) {
         if (this.displayGeneration == this.generation && slot < this.insertionHandles.size()) {
            return this.insertionHandles.get(slot);
         } else {
            Point3 a = slot == 0 ? this.handlePoint(0) : this.waypointPoint(slot - 1);
            Point3 b = slot == this.state.waypoints().size() ? this.handlePoint(1) : this.waypointPoint(slot);
            return a != null && b != null ? a.mix(b, 0.5) : null;
         }
      }

      private int midpointAt(double x, double y) {
         double best = 10.0F * EditorScreen.this.scale();
         int result = -1;

         for (int i = 0; i <= this.state.waypoints().size(); i++) {
            double[] xy = EditorScreen.this.project(this.midpoint(i));
            if (xy != null) {
               double d = Math.hypot(x - xy[0], y - xy[1]);
               if (d < best) {
                  best = d;
                  result = i;
               }
            }
         }

         return result;
      }

      private void controls() {
         int r = EditorScreen.this.right();
         int w = EditorScreen.this.canvasWidth();
         EditorScreen.this.control(w - 34, 4, 29, 27, "×", false, EditorScreen.this::onClose);
         EditorScreen.this.control(r - 90, 51, 83, 26, "视角 " + Math.floorMod(Math.round(EditorScreen.this.yaw), 360) + "°", false, () -> {
            EditorScreen.this.yaw = (EditorScreen.this.yaw + 15.0F) % 360.0F;
            EditorScreen.this.updateCamera();
            EditorScreen.this.init();
         });
         EditorScreen.this.control(r + 13, 93, 190, 27, "A 端 · " + this.kindLabel(this.state.start()), this.section == 0, () -> this.selectSection(0));
         EditorScreen.this.control(r + 13, 126, 190, 27, "B 端 · " + this.kindLabel(this.state.end()), this.section == 1, () -> this.selectSection(1));
         EditorScreen.this.control(r + 13, 159, 190, 27, "匝道体 · " + this.laneCount() + " 车道", this.section == 2, () -> this.selectSection(2));
         if (this.section < 2) {
            this.terminalControls(r, this.section == 0);
         } else {
            this.bodyControls(r);
         }

         this.buildButton = EditorScreen.this.control(r + 13, 396, 190, 28, "确认建造", true, this::finish);
         this.refreshBuildButton();
         EditorScreen.this.control(r + 13, 431, 92, 24, "重新选端", false, () -> {
            if (this.state.tuning()) {
               this.state.back();
               this.changed(false);
               EditorScreen.this.init();
            }
         }).active = this.state.tuning() && !EditorScreen.this.waiting;
         EditorScreen.this.control(r + 111, 431, 92, 24, "取消草稿", false, () -> {
            EditorScreen.this.reset();
            this.snapshot();
            EditorScreen.this.init();
         }).active = !EditorScreen.this.waiting;
         if (this.selected >= this.state.waypoints().size()) {
            this.selected = -1;
         }

         if (this.selected >= 0) {
            RampWaypoint point = this.state.waypoints().get(this.selected);
            EditorScreen.this.control(
               20,
               126,
               145,
               24,
               "点 " + (this.selected + 1) + " · " + this.elevationLabel(point.elevationMode()),
               false,
               () -> {
                  RampWaypoint old = this.state.waypoints().get(this.selected);
                  ElevationMode next = old.elevationMode() == ElevationMode.AUTO
                     ? ElevationMode.LOCKED_Y
                     : (old.elevationMode() == ElevationMode.LOCKED_Y ? ElevationMode.RELATIVE : ElevationMode.AUTO);
                  Point3 world = this.waypointPoint(this.selected);
                  Point3 saved = next == ElevationMode.RELATIVE
                     ? new Point3(world.x(), world.y() - FreeRampGeometry.baselineAt(this.state.draft(), world, this.graph), world.z())
                     : world;
                  this.state.waypoint(this.selected, new RampWaypoint(saved, next, old.tension()));
                  this.changed(true);
                  EditorScreen.this.init();
               }
            );
            EditBox y = EditorScreen.this.field(
               20,
               176,
               92,
               this.number(point.elevationMode() == ElevationMode.RELATIVE ? point.position().y() : this.waypointPoint(this.selected).y()),
               point.elevationMode() == ElevationMode.RELATIVE ? "相对两端基准偏移" : "途径点 Y"
            );
            EditorScreen.this.control(
               116,
               175,
               49,
               22,
               "设置",
               false,
               () -> this.numeric(
                  () -> {
                     double heightY = Double.parseDouble(y.getValue());
                     RampWaypoint old = this.state.waypoints().get(this.selected);
                     Point3 p = old.position();
                     double worldY = old.elevationMode() == ElevationMode.RELATIVE
                        ? heightY + FreeRampGeometry.baselineAt(this.state.draft(), p, this.graph)
                        : heightY;
                     if (!(worldY < EditorScreen.this.mc.level.getMinBuildHeight()) && !(worldY >= EditorScreen.this.mc.level.getMaxBuildHeight())) {
                        this.state.waypoint(this.selected, old.withPosition(new Point3(p.x(), heightY, p.z()), old.elevationMode() != ElevationMode.RELATIVE));
                     } else {
                        throw new IllegalArgumentException("标高超出世界高度");
                     }
                  }
               )
            );
            EditBox tension = EditorScreen.this.field(20, 224, 92, this.number(point.tension()), "曲线张力");
            EditorScreen.this.control(
               116,
               223,
               49,
               22,
               "设置",
               false,
               () -> this.numeric(
                  () -> this.state.waypoint(this.selected, this.state.waypoints().get(this.selected).withTension(Double.parseDouble(tension.getValue())))
               )
            );
            EditorScreen.this.control(20, 263, 68, 24, "−1 m", false, () -> this.lift(-1, 1.0));
            EditorScreen.this.control(96, 263, 69, 24, "+1 m", false, () -> this.lift(1, 1.0));
            EditorScreen.this.control(20, 298, 145, 25, "删除途径点", false, () -> {
               this.state.remove(this.selected);
               this.selected = Math.min(this.selected, this.state.waypoints().size() - 1);
               this.changed(true);
               EditorScreen.this.init();
            });
         }

         EditorScreen.this.toolbar(w);
         if (EditorScreen.this.waiting) {
            for (GuiEventListener child : EditorScreen.this.children()) {
               if (child instanceof AbstractWidget widget && widget.getY() >= 93 && widget.getY() < 456) {
                  widget.active = false;
               }
            }
         }
      }

      private void refreshBuildButton() {
         if (this.buildButton != null) {
            String label = this.state.stage() == FreeRampSession.Stage.ROUTING
               ? "结束绘制 · 进入微调"
               : (this.state.stage() == FreeRampSession.Stage.COMMITTED ? "正在建造…" : (this.commitWhenReady ? "校验通过后建造" : "确认建造"));
            this.buildButton.setMessage(Component.literal(label));
            this.buildButton.active = !EditorScreen.this.waiting
               && this.pickingEndpoint < 0
               && !this.terminalMenu
               && !this.jobPaused
               && (
                  this.state.stage() == FreeRampSession.Stage.ROUTING
                     || this.state.tuning() && (this.solvedGeneration != this.generation || this.solved == null || this.solved.valid())
               );
         }
      }

      private int laneCount() {
         return (int)this.state.profile().bands().stream().filter(b -> b.kind() == CrossSection.Kind.MOTOR).count();
      }

      private void selectSection(int value) {
         this.section = value;
         this.terminalMenu = false;
         this.pickingEndpoint = -1;
         EditorScreen.this.init();
      }

      private void chooseContinuation(boolean first) {
         if (!first && this.state.start() == null) {
            EditorScreen.this.status = "请先选择 A 起点，再选择 B 端续接口";
         } else {
            this.section = first ? 0 : 1;
            this.terminalMenu = false;
            this.pickingEndpoint = this.section;
            this.selected = -1;
            this.drag = -1;
            this.state.endGesture();
            this.snapshot();
            EditorScreen.this.status = "点击青色开放端口或道路末端横断面；道路中段不能用于节点续接 · Esc 返回";
            EditorScreen.this.init();
         }
      }

      private boolean pickContinuation(double x, double y) {
         Point3 at = this.pickPoint(x, y);
         boolean first = this.pickingEndpoint == 0;
         if (this.occupiedEndpoint) {
            EditorScreen.this.status = "该车道已被续接，请选择相邻的空闲车道";
            return true;
         } else if (at != null && EditorScreen.this.snapHover != null && EditorScreen.this.snapHover.mode() == RoadSnapping.Mode.NODE) {
            TerminalSpec opposite = first ? this.state.end() : this.state.start();
            if (opposite != null && EditorScreen.this.snapHover.node().equals(opposite.snapNodeId())) {
               EditorScreen.this.status = "两端不能续接到同一个道路节点，请选择另一个开放端口";
               return true;
            } else {
               TerminalSpec value = this.terminal(EditorScreen.this.snapHover, at);
               if (this.restrictedHit()) {
                  return true;
               } else if (value.kind() == TerminalKind.FREE_NODE && value.snapNodeId() != null) {
                  try {
                     FreeRampGeometry.resolve(
                        value, this.graph, this.state.reverseFlow(), this.state.profile(), first != this.state.reverseFlow(), this.state.alignmentId()
                     );
                  } catch (IllegalArgumentException var10) {
                     EditorScreen.this.status = var10.getMessage();
                     return true;
                  }

                  this.state.editGesture(() -> {
                     if (first && this.state.start() == null) {
                        this.state.begin(value);
                     } else if (!first && !this.state.tuning()) {
                        this.state.finish(value);
                     } else {
                        this.state.terminal(first, value);
                     }
                  });
                  if (first) {
                     this.startKindManual = true;
                     this.startPick = null;
                  }

                  this.pickingEndpoint = -1;
                  this.terminalMenu = false;
                  this.cursorLift = 0.0;
                  this.changed(this.state.tuning());
                  EditorScreen.this.status = (first ? "A 起点" : "B 终点") + "已续接道路末端 · 标高与端头方向继承原道路";
                  EditorScreen.this.init();
                  return true;
               } else {
                  EditorScreen.this.status = "该车道已被占用，请重新选择空闲车道";
                  return true;
               }
            }
         } else {
            EditorScreen.this.status = "这里不是开放端口，请点击青色端口或道路的末端；连接道路中段请选择车道渐变或地面平交";
            return true;
         }
      }

      private void chooseTerminalKind(boolean first, TerminalKind kind) {
         TerminalSpec old = first ? this.state.start() : this.state.end();
         if (old != null) {
            TerminalSpec value = old.withKind(kind);
            if (kind == TerminalKind.FREE_NODE) {
               value = new TerminalSpec(
                  kind,
                  old.hostRoadId(),
                  old.hostAlignmentId(),
                  old.hostStation(),
                  old.laneId(),
                  old.side(),
                  old.taperMode(),
                  old.taperLength(),
                  old.noseGuardLength(),
                  this.terminalPoint(old, first),
                  null
               );
            }

            if (first) {
               this.startKindManual = true;
            }

            this.state.terminal(first, value);
            this.terminalMenu = false;
            this.pickingEndpoint = -1;
            this.changed(true);
            EditorScreen.this.init();
         }
      }

      private boolean arrivalDirection(boolean first, TerminalSpec terminal) {
         return terminal != null
            && first == this.state.reverseFlow()
            && FreeRampGeometry.canChooseArrivalDirection(terminal, this.graph, this.state.alignmentId());
      }

      private void numeric(Runnable change) {
         try {
            change.run();
            this.changed(true);
            EditorScreen.this.init();
         } catch (IllegalArgumentException var3) {
            EditorScreen.this.status = var3 instanceof NumberFormatException ? "请输入有效数字" : var3.getMessage();
         }
      }

      private void terminalControls(int r, boolean first) {
         TerminalSpec terminal = first ? this.state.start() : this.state.end();
         if (this.pickingEndpoint >= 0) {
            EditorScreen.this.control(r + 13, 207, 190, 25, "节点续接 · 正在选择端口", true, () -> {}).active = false;
            EditorScreen.this.control(r + 13, 270, 190, 24, "取消选择端口", false, () -> {
               this.pickingEndpoint = -1;
               EditorScreen.this.status = "已返回端头编辑";
               EditorScreen.this.init();
            });
         } else if (terminal == null) {
            EditorScreen.this.control(r + 13, 207, 190, 25, "节点续接 · 点选开放端口", false, () -> this.chooseContinuation(first)).active = first
               || this.state.start() != null;
         } else {
            EditorScreen.this.control(r + 13, 207, 190, 25, this.kindLabel(terminal) + (this.terminalMenu ? "  ▾" : "  ▸"), this.terminalMenu, () -> {
               this.terminalMenu = !this.terminalMenu;
               EditorScreen.this.init();
            });
            if (this.terminalMenu) {
               int row = 0;
               RoadGraph.Segment host = terminal.hostRoadId() == null ? null : this.graph.segment(terminal.hostRoadId());
               if (host != null) {
                  for (TerminalKind kind : host.edge().profile().roadClass() == CrossSection.RoadClass.RAMP
                     ? List.of(TerminalKind.RAMP_FORK)
                     : (
                        host.edge().profile().roadClass() == CrossSection.RoadClass.ORDINARY
                           ? List.of(TerminalKind.LANE_TAPER, TerminalKind.SURFACE_JUNCTION)
                           : List.of(TerminalKind.LANE_TAPER)
                     )) {
                     EditorScreen.this.control(
                        r + 13,
                        240 + 31 * row++,
                        190,
                        25,
                        kind == TerminalKind.LANE_TAPER ? "车道渐变" : (kind == TerminalKind.SURFACE_JUNCTION ? "地面平交" : "匝道 Y 型分合流"),
                        terminal.kind() == kind,
                        () -> this.chooseTerminalKind(first, kind)
                     );
                  }
               }

               EditorScreen.this.control(
                  r + 13, 240 + 31 * row++, 190, 25, "节点续接 · 点选开放端口", terminal.snapNodeId() != null, () -> this.chooseContinuation(first)
               );
               EditorScreen.this.control(
                  r + 13,
                  240 + 31 * row,
                  190,
                  25,
                  "自由端点",
                  terminal.kind() == TerminalKind.FREE_NODE && terminal.snapNodeId() == null,
                  () -> this.chooseTerminalKind(first, TerminalKind.FREE_NODE)
               );
            } else {
               boolean arrival = this.arrivalDirection(first, terminal);
               if (terminal.kind() == TerminalKind.LANE_TAPER) {
                  EditorScreen.this.control(
                     r + 13,
                     240,
                     190,
                     25,
                     terminal.taperMode() == TaperMode.AUXILIARY
                        ? "增道 · 主线车道数不变"
                        : "借道" + (first != this.state.reverseFlow() ? "分出" : "汇入") + " · " + this.laneCount() + " 条车道",
                     terminal.taperMode() == TaperMode.LANE_DROP,
                     () -> {
                        this.state
                           .terminal(first, terminal.withTaperMode(terminal.taperMode() == TaperMode.AUXILIARY ? TaperMode.LANE_DROP : TaperMode.AUXILIARY));
                        this.changed(true);
                        EditorScreen.this.init();
                     }
                  );
                  if (arrival) {
                     EditorScreen.this.control(
                           r + 13,
                           270,
                           terminal.oppositeFlow() ? 92 : 190,
                           23,
                           terminal.oppositeFlow() ? "反向汇入" : "汇入方向 · 与主路同向",
                           terminal.oppositeFlow(),
                           () -> {
                              this.state.terminal(first, terminal.withOppositeFlow(!terminal.oppositeFlow()));
                              this.changed(true);
                              EditorScreen.this.init();
                           }
                        )
                        .setTooltip(Tooltip.create(Component.literal("只改变汇入端接出的车道方向；A → B / B → A 的匝道行驶方向保持不变。单向主路支持借道反向接出。")));
                  }

                  if (arrival && terminal.oppositeFlow()) {
                     EditorScreen.this.control(r + 111, 270, 92, 23, "中间 · " + terminal.divider().label, false, () -> {
                        this.state.terminal(first, terminal.withDivider(terminal.divider().next()));
                        this.changed(true);
                        EditorScreen.this.init();
                     }).setTooltip(Tooltip.create(Component.literal("点击切换形成双向路段后的中央分隔：双黄线、中央分隔带、中央护栏、中央绿化带。")));
                  }
               }

               if (terminal.kind() == TerminalKind.LANE_TAPER || terminal.kind() == TerminalKind.RAMP_FORK) {
                  int fieldY = arrival ? 312 : 291;
                  EditBox length = EditorScreen.this.field(r + 13, fieldY, 84, this.number(terminal.taperLength()), "渐变长度");
                  EditBox guard = EditorScreen.this.field(r + 109, fieldY, 94, this.number(terminal.noseGuardLength()), "鼻端延迟起坡");
                  EditorScreen.this.control(
                     r + 13,
                     arrival ? 341 : 323,
                     190,
                     arrival ? 22 : 24,
                     "应用渐变与起坡保护长度",
                     false,
                     () -> this.numeric(
                        () -> this.state
                           .terminal(
                              first, terminal.withTaperLength(Double.parseDouble(length.getValue())).withNoseGuardLength(Double.parseDouble(guard.getValue()))
                           )
                     )
                  );
               }

               if (terminal.hostRoadId() != null && terminal.kind() != TerminalKind.FREE_NODE) {
                  int y = arrival ? 370 : 360;
                  EditorScreen.this.control(
                     r + 13,
                     y,
                     55,
                     23,
                     "−1 m",
                     false,
                     () -> this.numeric(() -> this.state.terminal(first, terminal.withStation(Math.max(0.0, terminal.hostStation() - 1.0))))
                  );
                  EditorScreen.this.control(
                     r + 148,
                     y,
                     55,
                     23,
                     "+1 m",
                     false,
                     () -> this.numeric(() -> this.state.terminal(first, terminal.withStation(terminal.hostStation() + 1.0)))
                  );
               } else if (terminal.kind() == TerminalKind.FREE_NODE) {
                  EditorScreen.this.control(r + 13, 277, 190, 25, "节点续接 · 点选开放端口", false, () -> this.chooseContinuation(first));
               }
            }
         }
      }

      private void bodyControls(int r) {
         EditorScreen.this.control(r + 13, 210, 91, 25, "单车道", this.laneCount() == 1, () -> {
            this.state.profile(FreeRampSession.standardProfile(1));
            this.changed(true);
            EditorScreen.this.init();
         });
         EditorScreen.this.control(r + 111, 210, 92, 25, "双车道", this.laneCount() == 2, () -> {
            this.state.profile(FreeRampSession.standardProfile(2));
            this.changed(true);
            EditorScreen.this.init();
         });
         EditorScreen.this.control(r + 13, 244, 190, 25, "自动净空纵坡 · " + (this.state.autoElevation() ? "开" : "关"), this.state.autoElevation(), () -> {
            this.state.autoElevation(!this.state.autoElevation());
            this.changed(true);
            EditorScreen.this.init();
         });
         EditBox gap = EditorScreen.this.field(r + 87, 283, 65, this.number(this.state.clearance()), "净空（米）");
         EditorScreen.this.control(r + 158, 282, 45, 23, "设置", false, () -> this.numeric(() -> this.state.clearance(Double.parseDouble(gap.getValue()))));
         EditorScreen.this.control(
            r + 13,
            317,
            190,
            25,
            "结构 · " + this.state.structure().label,
            false,
            () -> {
               List<RoadGraph.Structure> modes = List.of(
                  RoadGraph.Structure.AUTO,
                  RoadGraph.Structure.GROUND,
                  RoadGraph.Structure.ELEVATED,
                  RoadGraph.Structure.TUNNEL,
                  RoadGraph.Structure.ARCH_TUNNEL,
                  RoadGraph.Structure.OPEN_CUT
               );
               this.state.structure(modes.get((modes.indexOf(this.state.structure()) + 1) % modes.size()));
               this.changed(true);
               EditorScreen.this.init();
            }
         );
         EditorScreen.this.control(r + 13, 351, 190, 25, this.state.reverseFlow() ? "行车方向 · B → A" : "行车方向 · A → B", this.state.reverseFlow(), () -> {
            this.state.reverseFlow(!this.state.reverseFlow());
            this.changed(true);
            EditorScreen.this.init();
         });
      }

      private void drawPanels(GuiGraphics g) {
         int r = EditorScreen.this.right();
         EditorScreen.panel(g, r, 48, 217, EditorScreen.this.rightPanelHeight(48));
         EditorScreen.label(g, "自由匝道", r + 14, 62, 1.6F);

         String phase = switch (this.state.stage()) {
            case PICK_START -> "1 / 3  选择起点";
            case ROUTING -> "2 / 3  绘制路径";
            case DRAFT_TUNING -> "3 / 3  微调并建造";
            case COMMITTED -> "正在建造";
         };
         g.drawString(EditorStyle.font(), phase, r + 104, 66, -10104595, false);
         EditorScreen.panel(g, 10, 48, 167, this.selected >= 0 ? 288 : 128);
         EditorScreen.label(g, "空间路径", 20, 64, 1.5F);
         g.drawString(EditorStyle.font(), "途径点 · " + this.state.waypoints().size(), 20, 88, -10104595, false);
         if (this.selected < 0) {
            g.drawString(EditorStyle.font(), "空地单击：加点", 20, 112, -1510925, false);
            g.drawString(EditorStyle.font(), "道路 / 双击 / Enter：结束", 20, 129, -1510925, false);
            g.drawString(EditorStyle.font(), "右键 / Ctrl+Z：撤回", 20, 146, -5456447, false);
         } else {
            EditorScreen.muted(g, this.state.waypoints().get(this.selected).elevationMode() == ElevationMode.RELATIVE ? "相对两端基准 (m)" : "标高 Y（米）", 20, 159);
            EditorScreen.muted(g, "曲线张力", 20, 207);
         }

         if (this.section == 2) {
            EditorScreen.muted(g, "净空 (m)", r + 13, 288);
         } else {
            TerminalSpec terminal = this.section == 0 ? this.state.start() : this.state.end();
            boolean arrival = this.arrivalDirection(this.section == 0, terminal);
            if (this.pickingEndpoint >= 0) {
               EditorStyle.fitLabel(g, "点击青色开放端口 · Esc 返回", r + 13, 247, 190, 1.1F, -10104595);
               EditorStyle.fitLabel(g, "道路中段请用车道渐变或地面平交", r + 13, 310, 190, 1.05F, -5456447);
            } else if (this.terminalMenu) {
               EditorStyle.fitLabel(g, "节点续接只连接未占用的道路末端", r + 13, 369, 190, 1.05F, -5456447);
            } else if (terminal != null) {
               if (terminal.kind() == TerminalKind.LANE_TAPER || terminal.kind() == TerminalKind.RAMP_FORK) {
                  int labelY = arrival ? 295 : 274;
                  EditorStyle.fieldCaption(g, "渐变", "m", r + 13, labelY, 84);
                  EditorStyle.fieldCaption(g, "鼻端保护", "m", r + 109, labelY, 94);
                  if (terminal.kind() == TerminalKind.RAMP_FORK) {
                     EditorStyle.fitLabel(g, "Y 型分合流 · 公共段自动衔接", r + 13, 247, 190, 1.1F, -5456447);
                  }
               } else if (terminal.kind() == TerminalKind.SURFACE_JUNCTION) {
                  EditorStyle.fitLabel(g, "T 型平交 · 停止线 / 人行横道", r + 13, 247, 190, 1.1F, -5456447);
               } else {
                  EditorStyle.fitLabel(g, terminal.snapNodeId() == null ? "自由落点：不连接已有道路" : "节点续接：连接已有道路的开放末端", r + 13, 247, 190, 1.1F, -5456447);
               }
            } else {
               EditorStyle.fitLabel(
                  g, this.section == 1 && this.state.start() == null ? "先选择 A 起点，再选择 B 终点" : "也可直接点选道路末端的横断面", r + 13, 247, 190, 1.1F, -5456447
               );
            }

            if (this.pickingEndpoint < 0
               && !this.terminalMenu
               && terminal != null
               && terminal.hostRoadId() != null
               && terminal.kind() != TerminalKind.FREE_NODE) {
               EditorStyle.fitLabel(g, this.number(terminal.hostStation()) + " m", r + 74, arrival ? 376 : 366, 70, 1.1F, -10104595);
            }
         }

         EditorScreen.this.drawNotice(g, 12, EditorScreen.this.draft != null);
      }

      private void overlay(GuiGraphics g) {
         if (this.pickingEndpoint >= 0) {
            for (FreeRampEndpointPicking.Port port : this.endpoints().ports()) {
               if (EditorScreen.this.eligible(port.roadId())) {
                  boolean blocked = this.restrictedRoad(port.roadId());

                  for (Point3 handle : port.handles(this.pickingEndpoint == 0 != this.state.reverseFlow())) {
                     double[] xy = EditorScreen.this.project(handle);
                     if (xy != null && EditorScreen.this.inView(xy[0], xy[1])) {
                        int x = (int)(xy[0] / EditorScreen.this.scale());
                        int y = (int)(xy[1] / EditorScreen.this.scale());
                        g.renderOutline(x - 6, y - 6, 13, 13, blocked ? -38808 : -10104595);
                     }
                  }

                  if (EditorScreen.this.snapHover != null && port.nodeId().equals(EditorScreen.this.snapHover.node())) {
                     double[] xy = EditorScreen.this.project(EditorScreen.this.snapHover.point());
                     if (xy != null) {
                        this.labelAt(g, blocked ? "暂不能新建匝道" : "节点续接 · 开放端口", xy, -12, blocked ? -38808 : -10104595);
                     }
                  }
               }
            }
         } else if (this.state.start() == null) {
            if (EditorScreen.this.hover != null) {
               double[] xy = EditorScreen.this.project(EditorScreen.this.hover);
               if (xy != null && EditorScreen.this.inView(xy[0], xy[1])) {
                  int x = (int)(xy[0] / EditorScreen.this.scale());
                  int y = (int)(xy[1] / EditorScreen.this.scale());
                  if (EditorScreen.this.snapHover != null && this.restrictedRoad(EditorScreen.this.snapHover.road())) {
                     g.renderOutline(x - 6, y - 6, 13, 13, -38808);
                     this.labelAt(g, "暂不能新建匝道", xy, -10, -38808);
                     return;
                  }

                  g.renderOutline(x - 6, y - 6, 13, 13, -10104595);

                  try {
                     this.labelAt(g, this.kindLabel(this.terminal(EditorScreen.this.snapHover, EditorScreen.this.hover)) + " · 自动顺向", xy, -10, -10104595);
                  } catch (IllegalArgumentException var13) {
                  }
               }
            }
         } else {
            for (int i = 0; i < 2 + this.state.waypoints().size(); i++) {
               Point3 point = this.handlePoint(i);
               double[] xy = EditorScreen.this.project(point);
               if (xy != null && EditorScreen.this.inView(xy[0], xy[1])) {
                  int x = (int)(xy[0] / EditorScreen.this.scale());
                  int y = (int)(xy[1] / EditorScreen.this.scale());
                  int color = i < 2 ? -22957 : -10104595;
                  if (i < 2) {
                     EditorStyle.box(g, x - 5, y - 5, 11, 11, color, -1510925);
                     if (this.section == i) {
                        g.renderOutline(x - 8, y - 8, 17, 17, color);
                     }
                  } else {
                     g.fill(x - 4, y - 5, x + 5, y + 6, color);
                     g.fill(x - 5, y - 3, x + 6, y + 4, color);
                     if (this.selected == i - 2) {
                        g.renderOutline(x - 8, y - 8, 17, 17, -723728);
                     }
                  }

                  String caption = i == 0
                     ? "A 起点"
                     : (i == 1 ? "B 终点" : "点 " + (i - 1) + " · " + this.elevationLabel(this.state.waypoints().get(i - 2).elevationMode()));
                  this.labelAt(g, caption, xy, -7, color);
                  if (i < 2 && this.solved != null) {
                     FreeRampGeometry.ResolvedTerminal terminal = i == 0 ? this.solved.start() : this.solved.end();
                     if (terminal != null && terminal.tangent() != null) {
                        Point3 tangent = terminal.tangent();
                        double length = Math.hypot(tangent.x(), tangent.z());
                        if (length > 1.0E-8) {
                           this.dashed(g, point.add(tangent.mul(-10.0 / length)), point.add(tangent.mul(10.0 / length)), -347034);
                        }
                     }
                  }
               }
            }

            if (this.state.tuning()) {
               for (int ix = 0; ix <= this.state.waypoints().size(); ix++) {
                  double[] xy = EditorScreen.this.project(this.midpoint(ix));
                  if (xy != null && EditorScreen.this.inView(xy[0], xy[1])) {
                     int xx = (int)(xy[0] / EditorScreen.this.scale());
                     int yx = (int)(xy[1] / EditorScreen.this.scale());
                     g.fill(xx - 3, yx, xx + 4, yx + 1, -5908004);
                     g.fill(xx, yx - 3, xx + 1, yx + 4, -5908004);
                  }
               }
            }

            if (this.state.stage() == FreeRampSession.Stage.ROUTING && EditorScreen.this.hover != null && this.requested != null) {
               double[] xy = EditorScreen.this.project(EditorScreen.this.hover);
               if (xy != null && EditorScreen.this.inView(xy[0], xy[1])) {
                  this.labelAt(g, this.kindLabel(this.requested.endTerminal()) + " · 自动顺向", xy, 10, -10104595);
               }
            }

            for (EditorScreen.FreeRampEditor.GuideLine line : this.goreOutline) {
               this.dashed(g, line.a(), line.b(), -861801);
            }

            for (EditorScreen.FreeRampEditor.GuideLabel label : this.terminalLabels) {
               double[] xy = EditorScreen.this.project(label.at());
               if (xy != null && EditorScreen.this.inView(xy[0], xy[1])) {
                  this.labelAt(g, label.label(), xy, -12, -18312);
               }
            }

            if (this.solved != null && this.solvedRibbon != null && !this.solved.curves().isEmpty()) {
               int count = this.solved.curves().size();
               int step = Math.max(1, (count + 7) / 8);

               for (int ixx = 0; ixx < count; ixx += step) {
                  RoadCurve curve = this.solved.curves().get(ixx);
                  Point3 tangent = curve.tangent(0.5);
                  double horizontal = Math.hypot(tangent.x(), tangent.z());
                  if (!(horizontal < 1.0E-8)) {
                     double grade = tangent.y() / horizontal * 100.0;
                     double[] xy = EditorScreen.this.project(curve.at(0.5));
                     if (xy != null && EditorScreen.this.inView(xy[0], xy[1])) {
                        this.labelAt(g, String.format(Locale.ROOT, "%+.1f%%", grade), xy, 7, Math.abs(grade) > 8.0 ? -34960 : -6164560);
                     }
                  }
               }

               for (FreeRampGeometry.Issue issue : this.solved.issues()) {
                  if (issue.position() != null) {
                     double[] xy = EditorScreen.this.project(issue.position());
                     if (xy != null && EditorScreen.this.inView(xy[0], xy[1])) {
                        int xx = (int)(xy[0] / EditorScreen.this.scale());
                        int yx = (int)(xy[1] / EditorScreen.this.scale());
                        g.renderOutline(xx - 5, yx - 5, 11, 11, issue.blocking() ? -38560 : -16272);
                     }
                  }
               }

               RoadRibbon ribbon = this.solvedRibbon;

               for (double meter : new double[]{this.solved.guardStart(), Math.max(0.0, ribbon.length() - this.solved.guardEnd())}) {
                  if (!(meter <= 0.0) && !(meter >= ribbon.length())) {
                     Point3 point = ribbon.station(meter).center();
                     double[] xy = EditorScreen.this.project(point);
                     if (xy != null && EditorScreen.this.inView(xy[0], xy[1])) {
                        this.labelAt(g, "起坡保护界", xy, -13, -1720443);
                     }
                  }
               }
            }
         }
      }

      private void labelAt(GuiGraphics g, String text, double[] xy, int offsetY, int color) {
         int x = (int)(xy[0] / EditorScreen.this.scale()) + 7;
         int y = Math.max(38, (int)(xy[1] / EditorScreen.this.scale()) + offsetY);
         int length = EditorStyle.font().width(text);
         int limit = y + 9 >= 48 && y <= EditorScreen.this.rightPanelBottom ? EditorScreen.this.right() - 8 : EditorScreen.this.canvasWidth() - 8;
         x = Math.min(x, limit - length);
         if (y + 9 >= 48 && y <= (this.selected >= 0 ? 336 : 176)) {
            x = Math.max(185, x);
         }

         g.drawString(EditorStyle.font(), text, x, y, color, true);
      }

      private void dashed(GuiGraphics g, Point3 a, Point3 b, int color) {
         double[] from = EditorScreen.this.project(a);
         double[] to = EditorScreen.this.project(b);
         if (from != null && to != null && EditorScreen.this.inView(from[0], from[1]) && EditorScreen.this.inView(to[0], to[1])) {
            double dx = (to[0] - from[0]) / EditorScreen.this.scale();
            double dy = (to[1] - from[1]) / EditorScreen.this.scale();
            double length = Math.hypot(dx, dy);
            if (!(length < 1.0)) {
               PoseStack pose = g.pose();
               pose.pushPose();
               pose.translate(from[0] / EditorScreen.this.scale(), from[1] / EditorScreen.this.scale(), 0.0);
               pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy, dx)));

               for (int x = 0; x < length; x += 9) {
                  g.fill(x, 0, (int)Math.min(length, (double)(x + 5)), 1, color);
               }

               pose.popPose();
            }
         }
      }

      private String number(double value) {
         return String.format(Locale.ROOT, "%.2f", value);
      }

      private String kindLabel(TerminalSpec terminal) {
         String var10000;
         if (terminal == null) {
            var10000 = "待选择";
         } else {
            switch (terminal.kind()) {
               case LANE_TAPER:
                  var10000 = "车道渐变";
                  break;
               case RAMP_FORK:
                  var10000 = "匝道 Y 型分合流";
                  break;
               case SURFACE_JUNCTION:
                  var10000 = "地面平交";
                  break;
               case FREE_NODE:
                  var10000 = terminal.snapNodeId() == null ? "自由端点" : "节点续接";
                  break;
               default:
                  throw new IncompatibleClassChangeError();
            }
         }

         return var10000;
      }

      private String elevationLabel(ElevationMode mode) {
         return switch (mode) {
            case AUTO -> "自动";
            case LOCKED_Y -> "锁定 Y";
            case RELATIVE -> "相对基准";
         };
      }

      private record GuideCache(List<EditorScreen.FreeRampEditor.GuideLine> outline, List<EditorScreen.FreeRampEditor.GuideLabel> labels) {
      }

      private record GuideLabel(Point3 at, String label) {
      }

      private record GuideLine(Point3 a, Point3 b) {
      }

      private record PreparedPreview(
         SpatialRoads index,
         Map<UUID, CityEditor.Surface> roads,
         Map<UUID, CityEditor.Surface> staged,
         Map<UUID, List<RoadFixtures.Part>> fixtures,
         List<EditorScreen.FreeRampEditor.GuideLine> outline,
         List<EditorScreen.FreeRampEditor.GuideLabel> labels
      ) {
      }
   }

   record PreviewTiming(long request, long generation, long sentAt, long receivedAt, long drawnAt, int polls) {
   }

   private record SlopeWarning(double severity, String text) {
   }

   private record TemplatePreview(
      List<CityEditor.Surface> roads, SpatialRoads index, Map<UUID, List<RoadJunctions.Hub>> hubs, List<Point3> ports, List<Point3> ends, List<String> labels
   ) {
   }

   record TollDraft(RoadRibbon ribbon, CrossSection profile, List<RoadPaint.Strip> ink) {
   }
}
